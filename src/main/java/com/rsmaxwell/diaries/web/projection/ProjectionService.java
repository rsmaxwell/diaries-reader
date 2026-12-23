package com.rsmaxwell.diaries.web.projection;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ProjectionService implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(ProjectionService.class);

    private final long replayTimeoutMillis;
    private final ExecutorService updater;
    private final ScheduledExecutorService timer;
    private final AtomicReference<ProjectionSnapshot> snapshot = new AtomicReference<>(ProjectionSnapshot.empty());
    private final AtomicReference<ProjectionStatus> status = new AtomicReference<>(ProjectionStatus.starting());

    private MutableProjectionState active = new MutableProjectionState();
    private MutableProjectionState staging;
    private long generation;
    private long replayEpoch;
    private boolean subscriptionsAcknowledged;
    private ProjectionManifest manifest;
    private RetainedTopicMembership membership;
    private String topicPrefix = "diaries";
    private ScheduledFuture<?> timeoutFuture;
    /** 0094-DEF: the current replay passed its timeout but keeps waiting for a matching manifest. */
    private boolean replayOverdue;
    private volatile boolean closed;

    public ProjectionService(Duration replayTimeout) {
        this.replayTimeoutMillis = positiveMillis(replayTimeout, "replay timeout");
        this.updater = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "diaries-reader-projection");
            thread.setDaemon(true);
            return thread;
        });
        this.timer = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "diaries-reader-replay-timer");
            thread.setDaemon(true);
            return thread;
        });
    }

    private static long positiveMillis(Duration duration, String name) {
        Objects.requireNonNull(duration, name);
        long millis = duration.toMillis();
        if (millis <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return millis;
    }

    public ProjectionSnapshot snapshot() {
        return snapshot.get();
    }

    public ProjectionStatus status() {
        return status.get();
    }

    public CompletableFuture<Void> beginReplay(boolean reconnect) {
        return beginReplay(reconnect, "diaries");
    }

    public CompletableFuture<Void> beginReplay(boolean reconnect, String prefix) {
        Objects.requireNonNull(prefix, "prefix");
        return submit(() -> {
            ensureOpen();
            replayEpoch++;
            replayOverdue = false;
            staging = new MutableProjectionState();
            topicPrefix = prefix;
            membership = new RetainedTopicMembership(prefix);
            manifest = null;
            subscriptionsAcknowledged = false;
            cancelReplayTimers();
            Instant now = Instant.now();
            ProjectionStatus previous = status.get();
            status.set(new ProjectionStatus(
                    true,
                    false,
                    false,
                    reconnect ? "rebuilding after reconnect" : "replaying retained state",
                    replayEpoch,
                    now,
                    previous.lastAcceptedUpdateAt(),
                    previous.invalidMessageCount(),
                    previous.tombstoneCount()));
            snapshot.set(ProjectionSnapshot.build(generation, active, SourceConnectionState.REPLAYING));
            long epoch = replayEpoch;
            timeoutFuture = timer.schedule(
                    () -> updater.execute(() -> replayTimedOut(epoch)),
                    replayTimeoutMillis,
                    TimeUnit.MILLISECONDS);
            log.info("Starting retained replay generation {} (reconnect={})", epoch, reconnect);
        });
    }

    public CompletableFuture<Void> subscriptionsAcknowledged() {
        return submit(() -> {
            ensureOpen();
            if (staging == null) {
                return;
            }
            subscriptionsAcknowledged = true;
            ProjectionStatus previous = status.get();
            status.set(new ProjectionStatus(
                    true,
                    true,
                    false,
                    previous.reason(),
                    previous.replayEpoch(),
                    previous.replayStartedAt(),
                    previous.lastAcceptedUpdateAt(),
                    previous.invalidMessageCount(),
                    previous.tombstoneCount()));
            evaluateReadiness();
        });
    }

    /** Manifest and data events share the same ordered projection executor. */
    public CompletableFuture<Void> acceptManifest(ProjectionManifest next) {
        return submit(() -> {
            ensureOpen();
            if (staging == null && !status.get().ready()) return;
            manifest = next;
            if (next == null && staging == null && status.get().ready()) {
                staging = new MutableProjectionState();
                staging.diaries.putAll(active.diaries);
                staging.pages.putAll(active.pages);
                staging.fragments.putAll(active.fragments);
                staging.marquees.putAll(active.marquees);
                staging.images.putAll(active.images);
                staging.invalidImageIds.addAll(active.invalidImageIds);
                replayEpoch++;
                replayOverdue = false;
                ProjectionStatus previous = status.get();
                status.set(new ProjectionStatus(true, subscriptionsAcknowledged, false,
                        "manifest invalidated", replayEpoch, Instant.now(), previous.lastAcceptedUpdateAt(),
                        previous.invalidMessageCount(), previous.tombstoneCount()));
                snapshot.set(ProjectionSnapshot.build(generation, active, SourceConnectionState.REPLAYING));
                long epoch = replayEpoch;
                timeoutFuture = timer.schedule(() -> updater.execute(() -> replayTimedOut(epoch)),
                        replayTimeoutMillis, TimeUnit.MILLISECONDS);
            }
            evaluateReadiness();
        });
    }

    /** For synthetic callers that have a decoded object rather than a raw MQTT topic. */
    public CompletableFuture<Void> accept(ProjectionEvent event) {
        Objects.requireNonNull(event, "event");
        return submit(() -> applyPublication(topicForEvent(event), event));
    }

    /** For MQTT callers: retain the exact topic, including noncanonical ID spelling. */
    public CompletableFuture<Void> accept(String topic, ProjectionEvent event) {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(event, "event");
        return submit(() -> applyPublication(topic, event));
    }

    private String topicForEvent(ProjectionEvent event) {
        String suffix = switch (event) {
            case ProjectionEvent.UpsertDiary e -> "diaries/" + e.value().id();
            case ProjectionEvent.UpsertPage e -> "pages/" + e.value().id();
            case ProjectionEvent.UpsertFragment e -> "fragments/" + e.value().id();
            case ProjectionEvent.UpsertMarquee e -> "marquees/" + e.value().id();
            case ProjectionEvent.UpsertImage e -> "images/" + e.value().id();
            case ProjectionEvent.Tombstone e -> e.type().topicSegment() + "/" + e.id();
        };
        return topicPrefix + "/" + suffix;
    }

    private void applyPublication(String topic, ProjectionEvent event) {
        ensureOpen();
        if (staging == null && !status.get().ready()) return;
        ProjectionStatus previous = status.get();
        boolean tombstone = event instanceof ProjectionEvent.Tombstone;
        long tombstones = previous.tombstoneCount() + (tombstone ? 1 : 0);
        Instant acceptedAt = Instant.now();
        membership.record(topic, tombstone);
        if (staging != null) {
            staging.apply(event);
            status.set(copyStatus(previous, acceptedAt, previous.invalidMessageCount(), tombstones));
            evaluateReadiness();
            return;
        }
        boolean changed = active.apply(event);
        status.set(copyStatus(previous, acceptedAt, previous.invalidMessageCount(), tombstones));
        if (changed) {
            generation++;
            snapshot.set(ProjectionSnapshot.build(generation, active, SourceConnectionState.READY));
        }
    }

    public CompletableFuture<Void> recordInvalidMessage() {
        return recordInvalidPublication(null, false, null);
    }

    public CompletableFuture<Void> recordInvalidImage(long imageId) {
        if (imageId <= 0) throw new IllegalArgumentException("imageId must be positive");
        return submit(() -> applyInvalidPublication(topicPrefix + "/images/" + imageId, false, imageId));
    }

    /** Count even rejected payloads and malformed IDs, atomically with rejection diagnostics. */
    public CompletableFuture<Void> recordInvalidPublication(String topic, boolean tombstone, Long imageId) {
        return submit(() -> applyInvalidPublication(topic, tombstone, imageId));
    }

    private void applyInvalidPublication(String topic, boolean tombstone, Long imageId) {
        ensureOpen();
        if (staging == null && !status.get().ready()) return;
        ProjectionStatus previous = status.get();
        if (topic != null) membership.record(topic, tombstone);
        boolean changed = imageId != null && (staging != null
                ? staging.markInvalidImage(imageId) : active.markInvalidImage(imageId));
        status.set(copyStatus(previous, previous.lastAcceptedUpdateAt(),
                previous.invalidMessageCount() + 1, previous.tombstoneCount()));
        if (staging != null) {
            evaluateReadiness();
        } else if (changed) {
            generation++;
            snapshot.set(ProjectionSnapshot.build(generation, active, SourceConnectionState.READY));
        }
    }

    public CompletableFuture<Void> disconnected(String reason) {
        return submit(() -> {
            staging = null;
            subscriptionsAcknowledged = false;
            cancelReplayTimers();
            ProjectionStatus previous = status.get();
            status.set(new ProjectionStatus(
                    false,
                    false,
                    false,
                    reason == null || reason.isBlank() ? "MQTT disconnected" : reason,
                    previous.replayEpoch(),
                    previous.replayStartedAt(),
                    previous.lastAcceptedUpdateAt(),
                    previous.invalidMessageCount(),
                    previous.tombstoneCount()));
            snapshot.set(ProjectionSnapshot.build(generation, active, SourceConnectionState.DISCONNECTED));
        });
    }

    public CompletableFuture<Void> failed(String reason, Throwable throwable) {
        return submit(() -> {
            staging = null;
            cancelReplayTimers();
            ProjectionStatus previous = status.get();
            status.set(new ProjectionStatus(
                    previous.mqttConnected(),
                    previous.subscriptionsAcknowledged(),
                    false,
                    reason,
                    previous.replayEpoch(),
                    previous.replayStartedAt(),
                    previous.lastAcceptedUpdateAt(),
                    previous.invalidMessageCount(),
                    previous.tombstoneCount()));
            snapshot.set(ProjectionSnapshot.build(generation, active, SourceConnectionState.FAILED));
            log.error("Projection failed: {}", reason, throwable);
        });
    }

    private ProjectionStatus copyStatus(
            ProjectionStatus previous,
            Instant acceptedAt,
            long invalidMessages,
            long tombstones) {
        return new ProjectionStatus(
                previous.mqttConnected(),
                previous.subscriptionsAcknowledged(),
                previous.ready(),
                previous.reason(),
                previous.replayEpoch(),
                previous.replayStartedAt(),
                acceptedAt,
                invalidMessages,
                tombstones);
    }

    private void evaluateReadiness() {
        if (closed || staging == null) return;
        if (subscriptionsAcknowledged && manifest != null && manifest.matches(membership.counts())) {
            completeReplay(replayEpoch);
            return;
        }
        ProjectionStatus previous = status.get();
        String reason = replayProgress();
        status.set(new ProjectionStatus(previous.mqttConnected(), subscriptionsAcknowledged,
                false, reason, previous.replayEpoch(), previous.replayStartedAt(),
                previous.lastAcceptedUpdateAt(), previous.invalidMessageCount(), previous.tombstoneCount()));
    }

    private String replayProgress() {
        return (replayOverdue ? "retained replay timed out; still waiting: " : "")
                + "retained replay: expected=" + (manifest == null ? "manifest unavailable" : manifest.counts())
                + ", received=" + membership.counts();
    }

    private void completeReplay(long epoch) {
        if (closed || staging == null || epoch != replayEpoch || !subscriptionsAcknowledged
                || manifest == null || !manifest.matches(membership.counts())) {
            return;
        }
        active = staging;
        staging = null;
        replayOverdue = false;
        generation++;
        cancelReplayTimers();
        ProjectionSnapshot next = ProjectionSnapshot.build(generation, active, SourceConnectionState.READY);
        snapshot.set(next);
        ProjectionStatus previous = status.get();
        status.set(new ProjectionStatus(
                true,
                true,
                true,
                "ready",
                previous.replayEpoch(),
                previous.replayStartedAt(),
                previous.lastAcceptedUpdateAt(),
                previous.invalidMessageCount(),
                previous.tombstoneCount()));
        log.info(
                "Published replay generation {} as snapshot {} "
                        + "(diaries={}, pages={}, fragments={}, marquees={}, images={})",
                epoch,
                generation,
                next.diariesById().size(),
                next.pagesById().size(),
                next.fragmentsById().size(),
                next.marqueesById().size(),
                next.imageCount());
    }

    private void replayTimedOut(long epoch) {
        if (closed || staging == null || epoch != replayEpoch) {
            return;
        }
        // 0094-DEF: report the timeout but keep the staging state and the epoch, so a manifest and data
        // that arrive later (e.g. a Responder that was down longer than the timeout) still complete this
        // replay. Nothing reaches the active snapshot until the counts match (0064-DEF).
        replayOverdue = true;
        String reason = replayProgress();
        snapshot.set(ProjectionSnapshot.build(generation, active, SourceConnectionState.FAILED));
        ProjectionStatus previous = status.get();
        status.set(new ProjectionStatus(
                previous.mqttConnected(),
                previous.subscriptionsAcknowledged(),
                false,
                reason,
                previous.replayEpoch(),
                previous.replayStartedAt(),
                previous.lastAcceptedUpdateAt(),
                previous.invalidMessageCount(),
                previous.tombstoneCount()));
        log.warn("Retained replay generation {} timed out; still waiting for a matching manifest: {}", epoch, reason);
    }

    private void cancelReplayTimers() {
        if (timeoutFuture != null) {
            timeoutFuture.cancel(false);
            timeoutFuture = null;
        }
    }

    private CompletableFuture<Void> submit(Runnable task) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        updater.execute(() -> {
            try {
                task.run();
                result.complete(null);
            } catch (Throwable throwable) {
                result.completeExceptionally(throwable);
            }
        });
        return result;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("projection service is closed");
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        cancelReplayTimers();
        updater.shutdown();
        timer.shutdown();
        try {
            updater.awaitTermination(5, TimeUnit.SECONDS);
            timer.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
