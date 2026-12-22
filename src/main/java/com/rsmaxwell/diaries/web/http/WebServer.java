package com.rsmaxwell.diaries.web.http;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.CRC32;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rsmaxwell.diaries.web.buildinfo.BuildInfo;
import com.rsmaxwell.diaries.web.config.AppConfig;
import com.rsmaxwell.diaries.web.model.DiaryItem;
import com.rsmaxwell.diaries.web.model.FragmentItem;
import com.rsmaxwell.diaries.web.model.FragmentPlacement;
import com.rsmaxwell.diaries.web.model.FragmentType;
import com.rsmaxwell.diaries.web.model.ImageItem;
import com.rsmaxwell.diaries.web.model.MarqueeItem;
import com.rsmaxwell.diaries.web.model.PageItem;
import com.rsmaxwell.diaries.web.model.RectangleItem;
import com.rsmaxwell.diaries.web.projection.ProjectionService;
import com.rsmaxwell.diaries.web.projection.ProjectionSnapshot;
import com.rsmaxwell.diaries.web.projection.ProjectionStatus;
import com.rsmaxwell.diaries.web.projection.ResolvedFragment;
import com.rsmaxwell.diaries.web.rendering.FragmentHtmlSanitizer;
import com.rsmaxwell.diaries.web.rendering.ImageUrlBuilder;
import com.rsmaxwell.diaries.web.rendering.ImageLinkUrlPolicy;
import com.rsmaxwell.diaries.web.rendering.PebbleRenderer;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

public final class WebServer implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(WebServer.class);

    private final AppConfig config;
    private final ProjectionService projection;
    private final BuildInfo buildInfo;
    private final FragmentHtmlSanitizer sanitizer;
    private final ImageUrlBuilder imageUrlBuilder;
    private final PebbleRenderer renderer;
    private final SiteUrls urls;
    private final DateTimeFormatter dateFormatter;
    private final DateTimeFormatter dayHeadingFormatter;
    private final DateTimeFormatter entryDayFormatter;
    private final DateTimeFormatter monthDayFormatter;
    private final String representationVersion;
    private final Javalin app;

    public WebServer(AppConfig config, ProjectionService projection, BuildInfo buildInfo) {
        this.config = config;
        this.projection = projection;
        this.buildInfo = buildInfo;
        sanitizer = new FragmentHtmlSanitizer();
        imageUrlBuilder = new ImageUrlBuilder(config.content());
        renderer = new PebbleRenderer();
        urls = new SiteUrls(config.http().basePath());
        dateFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(config.site().locale());
        dayHeadingFormatter = DateTimeFormatter.ofPattern("EEEE d", config.site().locale());
        entryDayFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", config.site().locale());
        monthDayFormatter = DateTimeFormatter.ofPattern("EEE d", config.site().locale());
        representationVersion = Integer.toUnsignedString((buildInfo.version() + "|" + buildInfo.buildId()
                + "|" + buildInfo.buildDate() + "|" + buildInfo.gitCommit()).hashCode(), 16)
                + "-" + staticAssetFingerprint();

        String rootPath = urls.path("/");
        String diariesPath = urls.legacyDiaries();
        String yearPath = urls.path("/{year}");
        String calendarMonthPath = urls.path("/{year}/{month}");
        String calendarDayPath = urls.path("/{year}/{month}/{day}");
        String calendarFragmentPath = urls.path("/{year}/{month}/{day}/{fragmentId}");
        String preamblePath = urls.path("/{year}/preamble");
        String epiloguePath = urls.path("/{year}/epilogue");
        String diaryPath = urls.path("/diaries/{diaryId}");
        String monthPath = urls.path("/diaries/{diaryId}/{year}/{month}");
        String dayPath = urls.path("/diaries/{diaryId}/{year}/{month}/{day}");
        String pagePath = urls.path("/diaries/{diaryId}/pages/{pageId}");
        String sourcePath = urls.path("/source/{diaryId}/{pageId}");
        String fragmentPath = urls.path("/fragments/{fragmentId}");
        String aboutPath = urls.path("/about");
        String livePath = urls.path("/health/live");
        String readyPath = urls.path("/health/ready");
        String faviconPath = urls.asset("favicon.ico");
        String cssPath = urls.asset("css/diaries.css");
        String jsPath = urls.asset("js/diaries.js");
        String manifestPath = urls.asset("app.webmanifest");
        List<String> iconNames = List.of("icon-192.png", "icon-512.png", "apple-touch-icon.png");

        app = Javalin.create(javalin -> {
            javalin.routes.before(this::applyCommonHeaders);
            javalin.routes.get(rootPath, ctx -> renderCalendarIndex(ctx, false));
            javalin.routes.head(rootPath, ctx -> renderCalendarIndex(ctx, true));
            if (!rootPath.endsWith("/") && !rootPath.equals("/")) {
                javalin.routes.get(rootPath + "/", ctx -> redirect(ctx, rootPath));
                javalin.routes.head(rootPath + "/", ctx -> redirect(ctx, rootPath));
            }
            javalin.routes.get(diariesPath, ctx -> redirect(ctx, urls.diaries()));
            javalin.routes.head(diariesPath, ctx -> redirect(ctx, urls.diaries()));
            javalin.routes.get(diaryPath, ctx -> renderDiary(ctx, false));
            javalin.routes.head(diaryPath, ctx -> renderDiary(ctx, true));
            // Register the literal /pages route before the similarly-shaped
            // /{year}/{month} route so "pages" cannot be captured as a year.
            javalin.routes.get(pagePath, ctx -> renderSourcePage(ctx, false));
            javalin.routes.head(pagePath, ctx -> renderSourcePage(ctx, true));
            javalin.routes.get(sourcePath, ctx -> renderSourcePage(ctx, false));
            javalin.routes.head(sourcePath, ctx -> renderSourcePage(ctx, true));
            javalin.routes.get(monthPath, ctx -> renderMonth(ctx, false));
            javalin.routes.head(monthPath, ctx -> renderMonth(ctx, true));
            javalin.routes.get(dayPath, ctx -> redirectDay(ctx, false));
            javalin.routes.head(dayPath, ctx -> redirectDay(ctx, true));
            javalin.routes.get(fragmentPath, ctx -> redirectFragment(ctx, false));
            javalin.routes.head(fragmentPath, ctx -> redirectFragment(ctx, true));
            javalin.routes.get(aboutPath, ctx -> renderAbout(ctx, false));
            javalin.routes.head(aboutPath, ctx -> renderAbout(ctx, true));
            javalin.routes.get(livePath, this::liveness);
            javalin.routes.head(livePath, this::liveness);
            javalin.routes.get(readyPath, this::readiness);
            javalin.routes.head(readyPath, this::readiness);
            javalin.routes.get(faviconPath, ctx -> serveAsset(ctx, "/static/favicon.ico", "image/x-icon"));
            javalin.routes.head(faviconPath, ctx -> serveAssetHead(ctx, "image/x-icon"));
            javalin.routes.get(cssPath, ctx -> serveAsset(ctx, "/static/css/diaries.css", "text/css; charset=utf-8"));
            javalin.routes.head(cssPath, ctx -> serveAssetHead(ctx, "text/css; charset=utf-8"));
            javalin.routes.get(jsPath, ctx -> serveAsset(ctx, "/static/js/diaries.js", "text/javascript; charset=utf-8"));
            javalin.routes.head(jsPath, ctx -> serveAssetHead(ctx, "text/javascript; charset=utf-8"));
            // 0085-FEAT: Home Screen web app (manifest and icons).
            javalin.routes.get(manifestPath, this::serveManifest);
            javalin.routes.head(manifestPath, ctx -> serveAssetHead(ctx, "application/manifest+json"));
            for (String icon : iconNames) {
                String iconPath = urls.asset("icons/" + icon);
                javalin.routes.get(iconPath, ctx -> serveAsset(ctx, "/static/icons/" + icon, "image/png"));
                javalin.routes.head(iconPath, ctx -> serveAssetHead(ctx, "image/png"));
            }

            // Register specific operational, provenance and compatibility routes first.
            // The generic calendar /{year}/... patterns otherwise consume paths such as
            // /health/ready, /2026/preamble and /diaries/11/pages/22.
            javalin.routes.get(yearPath, ctx -> renderYear(ctx, false));
            javalin.routes.head(yearPath, ctx -> renderYear(ctx, true));
            javalin.routes.get(preamblePath, ctx -> renderAnnualSection(ctx, FragmentPlacement.PREAMBLE, false));
            javalin.routes.head(preamblePath, ctx -> renderAnnualSection(ctx, FragmentPlacement.PREAMBLE, true));
            javalin.routes.get(epiloguePath, ctx -> renderAnnualSection(ctx, FragmentPlacement.EPILOGUE, false));
            javalin.routes.head(epiloguePath, ctx -> renderAnnualSection(ctx, FragmentPlacement.EPILOGUE, true));
            javalin.routes.get(calendarMonthPath, ctx -> renderCalendarMonth(ctx, false));
            javalin.routes.head(calendarMonthPath, ctx -> renderCalendarMonth(ctx, true));
            javalin.routes.get(calendarDayPath, ctx -> renderCalendarDay(ctx, false));
            javalin.routes.head(calendarDayPath, ctx -> renderCalendarDay(ctx, true));
            javalin.routes.get(calendarFragmentPath, ctx -> renderCalendarFragment(ctx, false));
            javalin.routes.head(calendarFragmentPath, ctx -> renderCalendarFragment(ctx, true));

            for (String path : List.of(rootPath, yearPath, calendarMonthPath, calendarDayPath,
                    calendarFragmentPath, preamblePath, epiloguePath, diariesPath, diaryPath, monthPath, dayPath,
                    pagePath, sourcePath, fragmentPath, aboutPath)) {
                javalin.routes.post(path, this::methodNotAllowed);
                javalin.routes.put(path, this::methodNotAllowed);
                javalin.routes.patch(path, this::methodNotAllowed);
                javalin.routes.delete(path, this::methodNotAllowed);
            }
            javalin.routes.error(HttpStatus.NOT_FOUND, ctx -> renderError(ctx, HttpStatus.NOT_FOUND,
                    "Page not found", "The requested diary page could not be found.", null, false));
            javalin.routes.exception(IllegalArgumentException.class, (exception, ctx) -> renderError(ctx,
                    HttpStatus.NOT_FOUND, "Page not found", "The requested diary page could not be found.", null, false));
            javalin.routes.exception(Exception.class, (exception, ctx) -> {
                String requestId = requestId(ctx);
                log.error("Unhandled HTTP rendering error, requestId={}", requestId, exception);
                renderError(ctx, HttpStatus.INTERNAL_SERVER_ERROR, "Unable to render page",
                        "The page could not be rendered. Please try again later.", requestId, false);
            });
        });
    }

    public void start() {
        app.start(config.http().host(), config.http().port());
        log.info("diaries-reader HTTP server listening on {}:{}{}", config.http().host(), port(), config.http().basePath());
    }

    public int port() {
        return app.port();
    }

    private void renderCalendarIndex(Context ctx, boolean head) {
        if (!requireReady(ctx, head)) return;
        ProjectionSnapshot snapshot = projection.snapshot();
        // 0085-FEAT: every year from the first to the last; years without entries are
        // shown but disabled.
        List<Integer> published = snapshot.calendarYears().stream().sorted().toList();
        List<Map<String, Object>> years = new ArrayList<>();
        if (!published.isEmpty()) {
            for (int year = published.get(0); year <= published.get(published.size() - 1); year++) {
                Map<String, Object> item = link(Integer.toString(year), urls.year(year));
                item.put("enabled", published.contains(year));
                years.add(item);
            }
        }
        Map<String, Object> model = commonModel(config.site().title(), ctx);
        model.put("years", years);
        model.put("empty", years.isEmpty());
        renderSnapshot(ctx, "year-index.peb", model, snapshot, "year-index", head);
    }

    private void renderYear(Context ctx, boolean head) {
        if (!requireReady(ctx, head)) return;
        ProjectionSnapshot snapshot = projection.snapshot();
        int year = pathYear(ctx);
        if (!urls.year(year).equals(ctx.path())) { redirect(ctx, urls.year(year)); return; }
        if (!snapshot.calendarYears().contains(year)) {
            renderNotFound(ctx, "Year not found", head);
            return;
        }
        // 0085-FEAT: all twelve months; months without entries are shown but disabled.
        List<YearMonth> publishedMonths = snapshot.monthsForYear(year);
        List<Map<String, Object>> months = new ArrayList<>();
        for (java.time.Month m : java.time.Month.values()) {
            YearMonth month = YearMonth.of(year, m);
            Map<String, Object> item = link(m.getDisplayName(TextStyle.FULL, config.site().locale()),
                    urls.calendarMonth(month));
            item.put("enabled", publishedMonths.contains(month));
            months.add(item);
        }
        Map<String, Object> model = commonModel(Integer.toString(year), ctx);
        model.put("year", year);
        model.put("months", months);
        model.put("preambleUrl", urls.annualSection(year, "preamble"));
        model.put("epilogueUrl", urls.annualSection(year, "epilogue"));
        model.put("hasPreamble", !snapshot.annualFragments(year, FragmentPlacement.PREAMBLE).isEmpty());
        model.put("hasEpilogue", !snapshot.annualFragments(year, FragmentPlacement.EPILOGUE).isEmpty());
        // 0085-FEAT: previous/next year for the bar's navigation.
        List<Integer> allYears = snapshot.calendarYears().stream().sorted().toList();
        int yearIndex = allYears.indexOf(year);
        model.put("hasPreviousYear", yearIndex > 0);
        model.put("hasNextYear", yearIndex >= 0 && yearIndex + 1 < allYears.size());
        model.put("previousYear", yearIndex > 0
                ? link(Integer.toString(allYears.get(yearIndex - 1)), urls.year(allYears.get(yearIndex - 1))) : null);
        model.put("nextYear", yearIndex >= 0 && yearIndex + 1 < allYears.size()
                ? link(Integer.toString(allYears.get(yearIndex + 1)), urls.year(allYears.get(yearIndex + 1))) : null);
        renderSnapshot(ctx, "year.peb", model, snapshot, "year-" + year, head);
    }

    private void renderCalendarMonth(Context ctx, boolean head) {
        renderCalendarPeriod(ctx, head, null, null);
    }

    private void renderCalendarDay(Context ctx, boolean head) {
        renderCalendarPeriod(ctx, head, pathDate(ctx), null);
    }

    private void renderCalendarFragment(Context ctx, boolean head) {
        renderCalendarPeriod(ctx, head, pathDate(ctx), positivePathLong(ctx, "fragmentId"));
    }

    private void renderCalendarPeriod(Context ctx, boolean head, LocalDate day, Long fragmentId) {
        if (!requireReady(ctx, head)) return;
        ProjectionSnapshot snapshot = projection.snapshot();
        YearMonth month = day == null ? pathMonth(ctx) : YearMonth.from(day);
        String canonical = fragmentId != null ? urls.calendarFragment(day, fragmentId)
                : day != null ? urls.calendarDay(day) : urls.calendarMonth(month);
        if (!canonical.equals(ctx.path())) {
            redirect(ctx, canonical);
            return;
        }
        List<ResolvedFragment> fragments = day == null
                ? snapshot.fragmentsForCalendarMonth(month) : snapshot.fragmentsForCalendarDay(day);
        if (fragments.isEmpty()) {
            renderNotFound(ctx, "Historical period not found", head);
            return;
        }
        ResolvedFragment selected = fragments.get(0);
        // Compatibility for old fragment query parameters; canonical selection uses the date path.
        String requestedId = fragmentId != null ? Long.toString(fragmentId) : ctx.queryParam("fragment");
        if (requestedId != null) {
            long id = positiveLong(requestedId, "fragment identifier");
            ResolvedFragment requested = snapshot.resolveFragment(id).orElse(null);
            if (requested == null) {
                renderNotFound(ctx, "Fragment not found", head);
                return;
            }
            if (fragmentId == null) {
                redirect(ctx, urls.calendarFragment(requested.fragment().date(), id));
                return;
            }
            if (!requested.fragment().date().equals(day)) {
                renderNotFound(ctx, "Fragment not found for historical date", head);
                return;
            }
            selected = requested;
        }
        long selectedId = selected.fragment().id();
        // 0085-FEAT: the Entry panel always shows one whole historical day: the
        // requested day, the day of the requested fragment, or (month URL) the
        // first day of the month. The Month panel lists every day of the month.
        LocalDate selectedDay = selected.fragment().date();
        List<ResolvedFragment> monthFragments = snapshot.fragmentsForCalendarMonth(month);
        List<ResolvedFragment> displayedFragments = day != null ? fragments
                : monthFragments.stream().filter(item -> item.fragment().date().equals(selectedDay)).toList();
        List<ResolvedFragment> chronology = snapshot.calendarMonths().stream()
                .flatMap(value -> snapshot.fragmentsForCalendarMonth(value).stream()).toList();
        List<Map<String, Object>> views = displayedFragments.stream().map(value -> {
            Map<String, Object> view = calendarFragmentView(value, month, value.fragment().id() == selectedId);
            int position = chronology.indexOf(value);
            view.put("previousUrl", position > 0
                    ? urls.calendarFragment(chronology.get(position - 1).fragment().date(),
                            chronology.get(position - 1).fragment().id()) : "");
            view.put("nextUrl", position >= 0 && position + 1 < chronology.size()
                    ? urls.calendarFragment(chronology.get(position + 1).fragment().date(),
                            chronology.get(position + 1).fragment().id()) : "");
            return view;
        }).toList();
        List<YearMonth> allMonths = snapshot.calendarMonths();
        int monthIndex = allMonths.indexOf(month);
        int selectedIndex = displayedFragments.indexOf(selected);
        int chronologyIndex = chronology.indexOf(selected);
        Map<String, Object> previousMonth = monthIndex > 0
                ? link(monthLabel(allMonths.get(monthIndex - 1)), urls.calendarMonth(allMonths.get(monthIndex - 1))) : null;
        Map<String, Object> nextMonth = monthIndex + 1 < allMonths.size()
                ? link(monthLabel(allMonths.get(monthIndex + 1)), urls.calendarMonth(allMonths.get(monthIndex + 1))) : null;
        Map<String, Object> model = commonModel(day == null ? monthLabel(month) : dateFormatter.format(day), ctx);
        model.put("month", Map.of("label", day == null ? monthLabel(month) : dateFormatter.format(day), "iso", month.toString()));
        model.put("calendarYearUrl", urls.year(month.getYear()));
        model.put("calendarMonthUrl", urls.calendarMonth(month));
        model.put("historicalDayView", day != null);
        model.put("historicalFragmentView", fragmentId != null);
        model.put("historicalYear", month.getYear());
        model.put("calendarMode", true);
        model.put("days", groupByDay(displayedFragments, views));
        model.put("viewer", views.get(selectedIndex));
        // All source-page marquees, including entries whose historical date is
        // outside the currently displayed day/month. This is display/provenance
        // data only; the canonical navigation remains historical-date based.
        List<Map<String, Object>> pageMarquees = new ArrayList<>();
        for (long pageId : displayedFragments.stream().map(item -> item.page().id()).distinct().toList()) {
            for (ResolvedFragment candidate : snapshot.fragmentsForPage(pageId)) {
                Map<String, Object> region = calendarFragmentView(candidate,
                        YearMonth.from(candidate.fragment().date()), false);
                if (Boolean.TRUE.equals(region.get("hasMarquee"))) pageMarquees.add(region);
            }
        }
        model.put("pageMarquees", pageMarquees);
        model.put("annualPreamble", List.of());
        model.put("annualEpilogue", List.of());
        model.put("hasPreviousMonth", previousMonth != null);
        model.put("hasNextMonth", nextMonth != null);
        model.put("previousMonth", previousMonth);
        model.put("nextMonth", nextMonth);
        if (fragmentId != null) {
            // The individual-entry page has only one transcript article, but
            // Previous/Next still follow the complete historical chronology.
            model.put("hasPreviousFragment", chronologyIndex > 0);
            model.put("hasNextFragment", chronologyIndex + 1 < chronology.size());
            model.put("previousFragment", chronologyIndex > 0
                    ? link("Previous fragment", urls.calendarFragment(
                            chronology.get(chronologyIndex - 1).fragment().date(),
                            chronology.get(chronologyIndex - 1).fragment().id())) : null);
            model.put("nextFragment", chronologyIndex + 1 < chronology.size()
                    ? link("Next fragment", urls.calendarFragment(
                            chronology.get(chronologyIndex + 1).fragment().date(),
                            chronology.get(chronologyIndex + 1).fragment().id())) : null);
        } else {
            model.put("hasPreviousFragment", selectedIndex > 0);
            model.put("hasNextFragment", selectedIndex + 1 < views.size());
            model.put("previousFragment", selectedIndex > 0 ? views.get(selectedIndex - 1) : null);
            model.put("nextFragment", selectedIndex + 1 < views.size() ? views.get(selectedIndex + 1) : null);
        }
        model.put("monthName", monthLabel(month));
        model.put("entryDay", Map.of("label", entryDayFormatter.format(selectedDay), "iso", selectedDay.toString(),
                "url", urls.calendarDay(selectedDay),
                "short", DateTimeFormatter.ofPattern("EEE d MMM yyyy", config.site().locale()).format(selectedDay)));
        model.put("monthDays", monthDays(monthFragments, selectedDay));
        List<LocalDate> chronologyDays = chronology.stream().map(item -> item.fragment().date()).distinct().toList();
        int dayIndex = chronologyDays.indexOf(selectedDay);
        model.put("hasPreviousDay", dayIndex > 0);
        model.put("hasNextDay", dayIndex >= 0 && dayIndex + 1 < chronologyDays.size());
        model.put("previousDay", dayIndex > 0 ? dayLink(chronologyDays.get(dayIndex - 1)) : null);
        model.put("nextDay", dayIndex >= 0 && dayIndex + 1 < chronologyDays.size()
                ? dayLink(chronologyDays.get(dayIndex + 1)) : null);
        model.put("monthOptions", snapshot.monthsForYear(month.getYear()).stream().map(m -> {
            Map<String, Object> option = link(monthLabel(m), urls.calendarMonth(m));
            option.put("selected", m.equals(month));
            return option;
        }).toList());
        renderSnapshot(ctx, "month-reader.peb", model, snapshot,
                "calendar-" + month + "-day-" + day + "-fragment-" + selectedId, head);
    }

    /** 0085-FEAT: one row per historical day in the month, for the Month panel. */
    private List<Map<String, Object>> monthDays(List<ResolvedFragment> monthFragments, LocalDate selectedDay) {
        List<Map<String, Object>> rows = new ArrayList<>();
        LocalDate previous = null;
        for (ResolvedFragment item : monthFragments) {
            LocalDate date = item.fragment().date();
            if (date.equals(previous)) continue;
            previous = date;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", monthDayFormatter.format(date));
            row.put("iso", date.toString());
            row.put("url", urls.calendarDay(date));
            row.put("snippet", snippet(item));
            row.put("current", date.equals(selectedDay));
            rows.add(row);
        }
        return rows;
    }

    private Map<String, Object> dayLink(LocalDate date) {
        Map<String, Object> link = link(DateTimeFormatter.ofPattern("EEEE d MMMM", config.site().locale()).format(date),
                urls.calendarDay(date));
        link.put("iso", date.toString());
        return link;
    }

    private static final java.util.regex.Pattern TAG = java.util.regex.Pattern.compile("<[^>]*>");
    private static final java.util.regex.Pattern SPACE = java.util.regex.Pattern.compile("\\s+");

    /** The opening words of a day's first entry as plain text (escaped later by Pebble). */
    static String snippet(ResolvedFragment resolved) {
        String text = resolved.fragment().text() == null ? "" : resolved.fragment().text();
        // Drop script/style bodies entirely; the text is escaped again when rendered.
        text = text.replaceAll("(?is)<(script|style)\\b.*?</\\1\\s*>", "");
        text = TAG.matcher(text.replaceAll("(?i)<br\\s*/?>|</p>", " ")).replaceAll("");
        text = text.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
        text = SPACE.matcher(text).replaceAll(" ").strip();
        if (text.isEmpty()) {
            text = resolved.image().map(ImageItem::caption).filter(caption -> caption != null && !caption.isBlank())
                    .orElse(resolved.fragment().effectiveType() == FragmentType.IMAGE ? "Image" : "");
        }
        return text.length() > 140 ? text.substring(0, 140).strip() + "…" : text;
    }

    private void renderAnnualSection(Context ctx, FragmentPlacement placement, boolean head) {
        if (!requireReady(ctx, head)) return;
        ProjectionSnapshot snapshot = projection.snapshot();
        int year = pathYear(ctx);
        List<FragmentItem> fragments = snapshot.annualFragments(year, placement);
        if (fragments.isEmpty()) {
            renderNotFound(ctx, "Annual section not found", head);
            return;
        }
        Map<String, Object> model = commonModel(year + " " + placement.name().toLowerCase(), ctx);
        model.put("year", year);
        model.put("section", placement == FragmentPlacement.PREAMBLE ? "Preamble" : "Epilogue");
        model.put("yearUrl", urls.year(year));
        model.put("fragments", annualFragmentViews(fragments, snapshot));
        renderSnapshot(ctx, "annual-section.peb", model, snapshot,
                "annual-" + year + "-" + placement, head);
    }

    private int pathYear(Context ctx) {
        try {
            int year = Integer.parseInt(ctx.pathParam("year"));
            if (year < 1 || year > 9999) throw new IllegalArgumentException("invalid year");
            return year;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("invalid year", exception);
        }
    }

    private void renderDiaryIndex(Context ctx, boolean head) {
        if (!requireReady(ctx, head)) return;
        ProjectionSnapshot snapshot = projection.snapshot();
        List<Map<String, Object>> diaries = snapshot.orderedDiaries().stream()
                .map(diary -> link(diary.name(), urls.diary(diary.id()))).toList();
        Map<String, Object> model = commonModel(config.site().title(), ctx);
        model.put("diaries", diaries);
        model.put("empty", diaries.isEmpty());
        renderSnapshot(ctx, "diary-index.peb", model, snapshot, "diary-index", head);
    }

    private void renderDiary(Context ctx, boolean head) {
        if (!requireReady(ctx, head)) return;
        ProjectionSnapshot snapshot = projection.snapshot();
        long diaryId = positivePathLong(ctx, "diaryId");
        if (!snapshot.diariesById().containsKey(diaryId)) {
            renderNotFound(ctx, "Source diary not found", head);
            return;
        }
        List<YearMonth> months = snapshot.monthsForDiary(diaryId);
        if (months.isEmpty()) { renderNotFound(ctx, "No historical entries", head); return; }
        String requestedMonth = ctx.queryParam("month");
        YearMonth target = requestedMonth == null ? months.get(0) : parseMonth(requestedMonth);
        if (!months.contains(target)) { renderNotFound(ctx, "Month not found", head); return; }
        redirect(ctx, urls.calendarMonth(target));
    }

    private void renderMonth(Context ctx, boolean head) {
        if (!requireReady(ctx, head)) return;
        ProjectionSnapshot snapshot = projection.snapshot();
        long diaryId = positivePathLong(ctx, "diaryId");
        YearMonth month = pathMonth(ctx);
        if (!snapshot.diariesById().containsKey(diaryId)
                || snapshot.fragmentsForMonth(diaryId, month).isEmpty()) {
            renderNotFound(ctx, "Source month not found", head); return;
        }
        String requested = ctx.queryParam("fragment");
        if (requested != null) {
            long fragmentId = positiveLong(requested, "fragment query parameter");
            ResolvedFragment fragment = snapshot.resolveFragment(fragmentId).orElse(null);
            if (fragment == null || fragment.diary().id() != diaryId
                    || !YearMonth.from(fragment.fragment().date()).equals(month)) {
                renderNotFound(ctx, "Fragment not found", head); return;
            }
            redirect(ctx, urls.calendarFragment(fragment.fragment().date(), fragmentId));
        } else {
            redirect(ctx, urls.calendarMonth(month));
        }
    }

    private List<Map<String, Object>> groupByDay(
            List<ResolvedFragment> fragments, List<Map<String, Object>> fragmentViews) {
        List<Map<String, Object>> days = new ArrayList<>();
        LocalDate currentDate = null;
        Map<String, Object> currentDay = null;
        for (int index = 0; index < fragments.size(); index++) {
            LocalDate date = fragments.get(index).fragment().date();
            if (!date.equals(currentDate)) {
                currentDate = date;
                currentDay = new LinkedHashMap<>();
                currentDay.put("date", dayHeadingFormatter.format(date));
                currentDay.put("iso", date.toString());
                currentDay.put("anchor", "day-" + date);
                currentDay.put("url", urls.calendarDay(date));
                currentDay.put("fragments", new ArrayList<Map<String, Object>>());
                days.add(currentDay);
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> dayFragments = (List<Map<String, Object>>) currentDay.get("fragments");
            dayFragments.add(fragmentViews.get(index));
        }
        return days;
    }

    private List<Map<String, Object>> annualFragmentViews(
            List<FragmentItem> fragments, ProjectionSnapshot snapshot) {
        return fragments.stream().map(fragment -> {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", fragment.id());
            view.put("html", sanitizer.sanitize(fragment.text(), null));
            view.put("fragmentType", fragmentTypeName(fragment));
            view.put("mediaUrl", null);
            view.put("mediaUnavailableText", null);
            if (fragment.effectiveType() == FragmentType.IMAGE) {
                if (fragment.imageId() == null) {
                    view.put("mediaUnavailableText", "No image selected");
                } else {
                    snapshot.imageById(fragment.imageId()).ifPresentOrElse(image -> {
                        view.put("mediaUrl", imageUrlBuilder.catalogueImageUrl(image.relativePath()));
                        view.put("mediaAltText", image.altText());
                        view.put("mediaCaption", image.caption());
                        view.put("imageLinkUrl", ImageLinkUrlPolicy.safeUrl(fragment.imageLinkUrl()));
                    }, () -> view.put("mediaUnavailableText", "Image unavailable"));
                }
            } else if (fragment.effectiveType() == FragmentType.UNKNOWN) {
                view.put("mediaUnavailableText", "Unsupported fragment type");
            }
            return view;
        }).toList();
    }

    private Map<String, Object> fragmentView(ResolvedFragment resolved, YearMonth month, boolean selected) {
        FragmentItem fragment = resolved.fragment();
        PageItem page = resolved.page();
        Map<String, Object> view = baseFragmentView(resolved);
        RectangleItem rectangle = Boolean.TRUE.equals(view.get("hasMarquee"))
                ? resolved.marquee().map(MarqueeItem::rectangle).orElse(null)
                : null;
        double x = rectangle == null ? 0 : Math.min(page.width(), Math.max(0, rectangle.x()));
        double y = rectangle == null ? 0 : Math.min(page.height(), Math.max(0, rectangle.y()));
        double right = rectangle == null ? 0 : Math.min(page.width(), rectangle.x() + rectangle.width());
        double bottom = rectangle == null ? 0 : Math.min(page.height(), rectangle.y() + rectangle.height());
        boolean hasMarquee = rectangle != null && right > x && bottom > y;
        String pageImageUrl = imageUrlBuilder.pageImageUrl(resolved.diary(), page);

        view.put("url", urls.monthFragment(resolved.diary().id(), month, fragment.id()));
        view.put("selected", selected);
        view.put("pageId", page.id());
        view.put("pageName", page.name());
        view.put("pageImageUrl", pageImageUrl);
        // Compatibility alias for the Step-1..7 template. Step 9 switches the
        // template to the explicitly named pageImageUrl field.
        view.put("imageUrl", pageImageUrl);
        view.put("pageWidth", page.width());
        view.put("pageHeight", page.height());
        view.put("hasMarquee", hasMarquee);
        view.put("x", hasMarquee ? x : 0);
        view.put("y", hasMarquee ? y : 0);
        view.put("width", hasMarquee ? right - x : 0);
        view.put("height", hasMarquee ? bottom - y : 0);
        return view;
    }

    private Map<String, Object> calendarFragmentView(ResolvedFragment resolved, YearMonth month, boolean selected) {
        Map<String, Object> view = fragmentView(resolved, month, selected);
        view.put("url", urls.calendarFragment(resolved.fragment().date(), resolved.fragment().id()));
        view.put("diaryName", resolved.diary().name());
        return view;
    }

    private Map<String, Object> baseFragmentView(ResolvedFragment resolved) {
        FragmentItem fragment = resolved.fragment();
        Map<String, Object> view = fragmentMediaView(resolved);
        view.put("id", fragment.id());
        view.put("anchor", "fragment-" + fragment.id());
        view.put("html", sanitizer.sanitize(
                fragment.text(),
                imageUrlBuilder.legacyFragmentImageBaseUrl(resolved.diary())));
        view.put("date", dateFormatter.format(fragment.date()));
        return view;
    }

    /**
     * Shared typed-media view used by both month-reader and source-page responses.
     *
     * <p>Catalogue Image metadata is copied as ordinary template data. Only
     * Fragment HTML is sanitized and later rendered through the existing
     * explicitly-raw HTML slot. Media URL, caption and alternative text are never
     * converted to HTML here, so Pebble's normal escaping remains in force when
     * Step 9 starts rendering them.</p>
     */
    Map<String, Object> fragmentMediaView(ResolvedFragment resolved) {
        FragmentItem fragment = resolved.fragment();
        FragmentType effectiveType = fragment.effectiveType();
        Map<String, Object> view = new LinkedHashMap<>();

        view.put("fragmentType", fragmentTypeName(fragment));
        view.put("mediaState", resolved.mediaState().name());
        view.put("hasMarquee",
                (effectiveType == FragmentType.TEXT || effectiveType == FragmentType.MARQUEE
                        || effectiveType == FragmentType.IMAGE)
                        && resolved.marquee().isPresent());
        view.put("sourcePageUrl", urls.page(resolved.diary().id(), resolved.page().id())
                + "#fragment-" + fragment.id());
        view.put("imageLinkUrl", null);
        view.put("mediaUrl", null);
        view.put("mediaAltText", null);
        view.put("mediaCaption", null);
        view.put("mediaWidth", null);
        view.put("mediaHeight", null);
        view.put("mediaUnavailableText", unavailableMediaText(resolved.mediaState()));

        if (effectiveType == FragmentType.IMAGE
                && resolved.mediaState() == ResolvedFragment.MediaState.AVAILABLE) {
            ImageItem image = resolved.image().orElseThrow(() -> new IllegalStateException(
                    "AVAILABLE IMAGE fragment has no resolved Image metadata: " + fragment.id()));
            view.put("mediaUrl", imageUrlBuilder.catalogueImageUrl(image.relativePath()));
            // Links only exist on resolved, displayed catalogue Images. The
            // existing file fallback is intentionally not wrapped in this URL.
            view.put("imageLinkUrl", ImageLinkUrlPolicy.safeUrl(fragment.imageLinkUrl()));
            view.put("mediaAltText", image.altText());
            view.put("mediaCaption", image.caption());
            view.put("mediaWidth", image.width());
            view.put("mediaHeight", image.height());
        }

        return view;
    }

    private static String fragmentTypeName(FragmentItem fragment) {
        if (fragment.type() == FragmentType.UNKNOWN) {
            return fragment.rawType();
        }
        return fragment.effectiveType().name();
    }

    private static String unavailableMediaText(ResolvedFragment.MediaState state) {
        return switch (state) {
            case NO_SELECTION -> "No image selected";
            case MISSING_METADATA, INVALID_METADATA -> "Image unavailable";
            case UNSUPPORTED_TYPE -> "Unsupported fragment type";
            case NOT_APPLICABLE, AVAILABLE -> null;
        };
    }

    private void redirectDay(Context ctx, boolean head) {
        if (!requireReady(ctx, head)) return;
        ProjectionSnapshot snapshot = projection.snapshot();
        long diaryId = positivePathLong(ctx, "diaryId");
        if (!snapshot.diariesById().containsKey(diaryId)) {
            renderNotFound(ctx, "Diary not found", head);
            return;
        }
        LocalDate date = pathDate(ctx);
        List<FragmentItem> fragments = snapshot.fragmentsForDay(diaryId, date);
        if (fragments.isEmpty()) {
            renderNotFound(ctx, "Diary day not found", head);
            return;
        }
        redirect(ctx, urls.calendarDay(date));
    }

    private void renderSourcePage(Context ctx, boolean head) {
        if (!requireReady(ctx, head)) return;
        ProjectionSnapshot snapshot = projection.snapshot();
        long diaryId = positivePathLong(ctx, "diaryId");
        long pageId = positivePathLong(ctx, "pageId");
        DiaryItem diary = snapshot.diariesById().get(diaryId);
        PageItem page = snapshot.pagesById().get(pageId);
        if (diary == null || page == null || page.diaryId() != diaryId) {
            renderNotFound(ctx, "Source page not found", head);
            return;
        }
        List<ResolvedFragment> pageFragments = snapshot.fragmentsForPage(pageId);
        if (ctx.path().startsWith(urls.legacyDiaries() + "/") && !pageFragments.isEmpty()
                && pageFragments.stream().map(item -> item.fragment().date()).distinct().count() == 1) {
            redirect(ctx, urls.calendarFragment(pageFragments.get(0).fragment().date(),
                    pageFragments.get(0).fragment().id()));
            return;
        }
        List<Map<String, Object>> fragments = new ArrayList<>();
        for (ResolvedFragment resolved : pageFragments) {
            FragmentItem fragment = resolved.fragment();
            Map<String, Object> view = baseFragmentView(resolved);
            view.put("monthUrl", urls.calendarFragment(fragment.date(), fragment.id()));
            RectangleItem rectangle = Boolean.TRUE.equals(view.get("hasMarquee"))
                    ? resolved.marquee().map(MarqueeItem::rectangle).orElse(null)
                    : null;
            view.put("x", rectangle == null ? 0 : rectangle.x());
            view.put("y", rectangle == null ? 0 : rectangle.y());
            view.put("width", rectangle == null ? 0 : rectangle.width());
            view.put("height", rectangle == null ? 0 : rectangle.height());
            fragments.add(view);
        }
        Map<String, Object> model = commonModel(page.name() + " – " + diary.name(), ctx);
        model.put("diary", Map.of("name", diary.name(), "url", urls.diaries()));
        String pageImageUrl = imageUrlBuilder.pageImageUrl(diary, page);
        model.put("page", Map.of(
                "name", page.name(),
                "width", page.width(),
                "height", page.height(),
                "pageImageUrl", pageImageUrl,
                // Compatibility alias for the current Step-1..7 source-page template.
                "imageUrl", pageImageUrl));
        model.put("fragments", fragments);
        model.put("hasFragments", !fragments.isEmpty());
        renderSnapshot(ctx, "source-page.peb", model, snapshot, "page-" + pageId, head);
    }

    private void redirectFragment(Context ctx, boolean head) {
        if (!requireReady(ctx, head)) return;
        ProjectionSnapshot snapshot = projection.snapshot();
        long fragmentId = positivePathLong(ctx, "fragmentId");
        ResolvedFragment resolved = snapshot.resolveFragment(fragmentId).orElse(null);
        if (resolved != null) {
            redirect(ctx, urls.calendarFragment(resolved.fragment().date(), fragmentId));
            return;
        }
        FragmentItem annual = snapshot.annualFragment(fragmentId).orElse(null);
        if (annual != null) {
            redirect(ctx, urls.annualSection(annual.year(), annual.placement() == FragmentPlacement.PREAMBLE
                    ? "preamble" : "epilogue") + "#fragment-" + fragmentId);
            return;
        }
        renderNotFound(ctx, "Fragment not found", head);
    }

    private void renderAbout(Context ctx, boolean head) {
        Map<String, Object> model = commonModel("About", ctx);
        model.put("build", buildInfo.asMap());
        model.put("projection", statusView(projection.status(), projection.snapshot()));
        renderHtml(ctx, "about.peb", model, HttpStatus.OK, head);
    }

    private void liveness(Context ctx) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", "UP");
        payload.put("service", buildInfo.name());
        payload.put("version", buildInfo.version());
        ctx.status(HttpStatus.OK).json(payload);
    }

    private void readiness(Context ctx) {
        ProjectionStatus status = projection.status();
        ProjectionSnapshot snapshot = projection.snapshot();
        ctx.status(status.ready() ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).json(statusView(status, snapshot));
    }

    private Map<String, Object> statusView(ProjectionStatus status, ProjectionSnapshot snapshot) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", status.ready() ? "UP" : "DOWN");
        payload.put("reason", status.reason());
        payload.put("mqttConnected", status.mqttConnected());
        payload.put("subscriptionsAcknowledged", status.subscriptionsAcknowledged());
        payload.put("generation", snapshot.generation());
        payload.put("diaries", snapshot.diariesById().size());
        payload.put("pages", snapshot.pagesById().size());
        payload.put("fragments", snapshot.fragmentsById().size());
        payload.put("marquees", snapshot.marqueesById().size());
        payload.put("images", snapshot.imageCount());
        payload.put("invalidMessages", status.invalidMessageCount());
        payload.put("tombstones", status.tombstoneCount());
        payload.put("relationships", snapshot.relationshipDiagnostics());
        payload.put("lastAcceptedUpdateAt", status.lastAcceptedUpdateAt() == null
                ? null : status.lastAcceptedUpdateAt().toString());
        return payload;
    }

    private boolean requireReady(Context ctx, boolean head) {
        ProjectionStatus status = projection.status();
        if (status.ready()) return true;
        ctx.header("Retry-After", "3");
        Map<String, Object> model = commonModel("Temporarily unavailable", ctx);
        model.put("reason", "The diary projection is synchronising. Please try again shortly.");
        renderHtml(ctx, "unavailable.peb", model, HttpStatus.SERVICE_UNAVAILABLE, head);
        return false;
    }

    private void renderSnapshot(Context ctx, String template, Map<String, Object> model,
            ProjectionSnapshot snapshot, String identity, boolean head) {
        String etag = "\"b" + representationVersion + "-g" + snapshot.generation()
                + "-" + Integer.toUnsignedString(identity.hashCode(), 16) + "\"";
        ctx.header("ETag", etag);
        ctx.header("Cache-Control", "public, max-age=0, must-revalidate");
        if (etag.equals(ctx.header("If-None-Match"))) {
            ctx.status(HttpStatus.NOT_MODIFIED);
            return;
        }
        renderHtml(ctx, template, model, HttpStatus.OK, head);
    }

    private void renderNotFound(Context ctx, String title, boolean head) {
        renderError(ctx, HttpStatus.NOT_FOUND, title, "The requested content is not available.", null, head);
    }

    private void renderError(Context ctx, HttpStatus status, String title, String message,
            String requestId, boolean head) {
        Map<String, Object> model = commonModel(title, ctx);
        model.put("statusCode", status.getCode());
        model.put("message", message);
        model.put("requestId", requestId);
        renderHtml(ctx, "error.peb", model, status, head);
    }

    private void renderHtml(Context ctx, String template, Map<String, Object> model,
            HttpStatus status, boolean head) {
        ctx.status(status).contentType("text/html; charset=utf-8");
        if (!head) ctx.html(renderer.render(template, model));
    }

    private Map<String, Object> commonModel(String pageTitle, Context ctx) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("editorUrl", System.getenv().getOrDefault("DIARIES_EDITOR_PUBLIC_URL", "/diaries-editor/"));
        model.put("siteTitle", config.site().title());
        model.put("siteDescription", config.site().description());
        model.put("pageTitle", pageTitle);
        model.put("homeUrl", urls.path("/"));
        model.put("diariesUrl", urls.diaries());
        model.put("yearsUrl", urls.path("/"));
        model.put("aboutUrl", urls.path("/about"));
        model.put("faviconUrl", urls.asset("favicon.ico") + "?v=" + representationVersion);
        model.put("cssUrl", urls.asset("css/diaries.css") + "?v=" + representationVersion);
        model.put("jsUrl", urls.asset("js/diaries.js") + "?v=" + representationVersion);
        model.put("manifestUrl", urls.asset("app.webmanifest") + "?v=" + representationVersion);
        model.put("appleTouchIconUrl", urls.asset("icons/apple-touch-icon.png") + "?v=" + representationVersion);
        model.put("canonicalUrl", config.http().publicBaseUrl() + ctx.path());
        model.put("version", buildInfo.version());
        return model;
    }

    private Map<String, Object> monthLink(long diaryId, YearMonth month) {
        Map<String, Object> item = link(monthLabel(month), urls.month(diaryId, month));
        item.put("value", month.toString());
        return item;
    }

    private String monthLabel(YearMonth month) {
        return month.getMonth().getDisplayName(TextStyle.FULL, config.site().locale()) + " " + month.getYear();
    }

    private static Map<String, Object> link(String label, String url) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("label", label);
        result.put("url", url);
        return result;
    }

    private long positivePathLong(Context ctx, String name) {
        return positiveLong(ctx.pathParam(name), "path parameter " + name);
    }

    private static long positiveLong(String text, String name) {
        try {
            long value = Long.parseLong(text);
            if (value <= 0) throw new IllegalArgumentException();
            return value;
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("invalid " + name);
        }
    }

    private YearMonth pathMonth(Context ctx) {
        try {
            return YearMonth.of(Integer.parseInt(ctx.pathParam("year")), Integer.parseInt(ctx.pathParam("month")));
        } catch (NumberFormatException | DateTimeException exception) {
            throw new IllegalArgumentException("invalid diary month", exception);
        }
    }

    private static YearMonth parseMonth(String value) {
        try {
            return YearMonth.parse(value);
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException("invalid diary month", exception);
        }
    }

    private LocalDate pathDate(Context ctx) {
        try {
            return LocalDate.of(Integer.parseInt(ctx.pathParam("year")),
                    Integer.parseInt(ctx.pathParam("month")), Integer.parseInt(ctx.pathParam("day")));
        } catch (NumberFormatException | DateTimeException exception) {
            throw new IllegalArgumentException("invalid diary date", exception);
        }
    }

    private void methodNotAllowed(Context ctx) {
        ctx.header("Allow", "GET, HEAD");
        renderError(ctx, HttpStatus.METHOD_NOT_ALLOWED, "Read-only site",
                "This site accepts only GET and HEAD requests for diary content.", null, false);
    }

    private void applyCommonHeaders(Context ctx) {
        ctx.attribute("requestId", UUID.randomUUID().toString());
        ctx.header("X-Content-Type-Options", "nosniff");
        ctx.header("Referrer-Policy", "strict-origin-when-cross-origin");
        ctx.header("X-Frame-Options", "DENY");
        ctx.header("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        String imageSources = imageCspSource().equals("'self'") ? "'self'" : "'self' " + imageCspSource();
        ctx.header("Content-Security-Policy", "default-src 'none'; style-src 'self'; script-src 'self'; img-src "
                + imageSources
                + " data:; manifest-src 'self'; connect-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'");
    }

    private String imageCspSource() {
        String configured = config.content().publicResponderBaseUrl();
        if (configured.startsWith("/")) return "'self'";
        URI uri = URI.create(configured);
        return uri.getScheme() + "://" + uri.getAuthority();
    }

    private String requestId(Context ctx) {
        String value = ctx.attribute("requestId");
        return value == null ? UUID.randomUUID().toString() : value;
    }

    /** Include actual static content, not just build metadata, in the cache key.
     * The synthetic harness deliberately has constant BuildInfo across runs.
     */
    private static String staticAssetFingerprint() {
        CRC32 crc = new CRC32();
        for (String resource : List.of("/static/css/diaries.css", "/static/js/diaries.js", "/static/favicon.ico",
                "/static/icons/icon-192.png", "/static/icons/icon-512.png", "/static/icons/apple-touch-icon.png")) {
            try (InputStream input = WebServer.class.getResourceAsStream(resource)) {
                if (input == null) throw new IllegalStateException("Missing Reader asset: " + resource);
                byte[] content = input.readAllBytes();
                crc.update(content, 0, content.length);
            } catch (IOException e) {
                throw new IllegalStateException("Unable to fingerprint Reader asset: " + resource, e);
            }
        }
        return Long.toHexString(crc.getValue());
    }

    private void serveAsset(Context ctx, String resource, String contentType) throws IOException {
        try (InputStream input = WebServer.class.getResourceAsStream(resource)) {
            if (input == null) {
                ctx.status(HttpStatus.NOT_FOUND);
                return;
            }
            ctx.contentType(contentType);
            ctx.header("Cache-Control", "public, max-age=3600");
            ctx.result(input.readAllBytes());
        }
    }

    /**
     * 0085-FEAT: web app manifest, so the Reader can be added to the Home Screen and
     * opened without the browser's bars. Generated because the paths depend on the
     * configured base path.
     */
    String manifestJson() {
        String root = urls.path("/");
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("name", config.site().title());
        manifest.put("short_name", "Diaries");
        manifest.put("description", config.site().description());
        manifest.put("id", root);
        manifest.put("start_url", root);
        manifest.put("scope", root);
        manifest.put("display", "standalone");
        manifest.put("background_color", "#f6f1e7");
        manifest.put("theme_color", "#fffdf8");
        List<Map<String, Object>> icons = new ArrayList<>();
        icons.add(Map.of("src", urls.asset("icons/icon-192.png") + "?v=" + representationVersion,
                "sizes", "192x192", "type", "image/png", "purpose", "any"));
        icons.add(Map.of("src", urls.asset("icons/icon-512.png") + "?v=" + representationVersion,
                "sizes", "512x512", "type", "image/png", "purpose", "any"));
        icons.add(Map.of("src", urls.asset("icons/icon-512.png") + "?v=" + representationVersion,
                "sizes", "512x512", "type", "image/png", "purpose", "maskable"));
        manifest.put("icons", icons);
        try {
            return new ObjectMapper().writeValueAsString(manifest);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to write the web app manifest", e);
        }
    }

    private void serveManifest(Context ctx) {
        ctx.contentType("application/manifest+json");
        ctx.header("Cache-Control", "public, max-age=3600");
        ctx.result(manifestJson());
    }

    private void serveAssetHead(Context ctx, String contentType) {
        ctx.status(HttpStatus.OK).contentType(contentType);
        ctx.header("Cache-Control", "public, max-age=3600");
    }

    private static void redirect(Context ctx, String location) {
        ctx.status(HttpStatus.FOUND).header("Location", location);
    }

    @Override
    public void close() {
        app.stop();
    }
}
