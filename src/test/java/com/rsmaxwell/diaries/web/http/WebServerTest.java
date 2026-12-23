package com.rsmaxwell.diaries.web.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.rsmaxwell.diaries.web.TestData;
import com.rsmaxwell.diaries.web.buildinfo.BuildInfo;
import com.rsmaxwell.diaries.web.model.MarqueeItem;
import com.rsmaxwell.diaries.web.model.FragmentItem;
import com.rsmaxwell.diaries.web.model.ImageItem;
import com.rsmaxwell.diaries.web.model.RectangleItem;
import com.rsmaxwell.diaries.web.projection.ProjectionEvent;
import com.rsmaxwell.diaries.web.projection.ProjectionService;

class WebServerTest {
    private final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(3)).build();


    @Test
    void readerTitleAndSharedEditorFaviconAreAvailableUnderBasePath() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            server.start();
            HttpResponse<String> page = get(server, "/reader/2026/09");
            assertThat(page.statusCode()).isEqualTo(200);
            assertThat(page.body()).contains("<title>Diaries Reader</title>",
                    "rel=\"icon\" type=\"image/x-icon\" href=\"/reader/assets/favicon.ico?v=");

            HttpRequest iconRequest = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + server.port() + "/reader/assets/favicon.ico"))
                    .GET().build();
            HttpResponse<byte[]> icon = client.send(iconRequest, HttpResponse.BodyHandlers.ofByteArray());
            assertThat(icon.statusCode()).isEqualTo(200);
            assertThat(icon.headers().firstValue("Content-Type")).contains("image/x-icon");
            assertThat(icon.body()).isNotEmpty();
            HttpResponse<String> head = send(server, "/reader/assets/favicon.ico", "HEAD", null, null);
            assertThat(head.statusCode()).isEqualTo(200);
        }
    }

    @Test
    void homeScreenWebAppManifestAndIconsAreServedUnderBasePath() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            server.start();
            HttpResponse<String> page = get(server, "/reader/2026/09");
            assertThat(page.body()).contains("rel=\"manifest\" href=\"/reader/assets/app.webmanifest?v=",
                    "rel=\"apple-touch-icon\" href=\"/reader/assets/icons/apple-touch-icon.png?v=",
                    "name=\"apple-mobile-web-app-capable\" content=\"yes\"", "viewport-fit=cover",
                    "data-install-hint aria-label=\"Install Diaries\" hidden", "Add to Home Screen",
                    "data-install-steps=\"android\"", "Install app");
            assertThat(page.headers().firstValue("Content-Security-Policy"))
                    .hasValueSatisfying(value -> assertThat(value).contains("manifest-src 'self'", "img-src 'self'"));

            HttpResponse<String> manifest = get(server, "/reader/assets/app.webmanifest");
            assertThat(manifest.statusCode()).isEqualTo(200);
            assertThat(manifest.headers().firstValue("Content-Type")).hasValueSatisfying(
                    value -> assertThat(value).startsWith("application/manifest+json"));
            assertThat(manifest.body()).contains("\"start_url\":\"/reader\"", "\"scope\":\"/reader\"",
                    "\"display\":\"standalone\"", "/reader/assets/icons/icon-512.png?v=", "\"maskable\"");

            for (String icon : new String[] { "icon-192.png", "icon-512.png", "apple-touch-icon.png" }) {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create("http://127.0.0.1:" + server.port() + "/reader/assets/icons/" + icon))
                        .GET().build();
                HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                assertThat(response.statusCode()).as(icon).isEqualTo(200);
                assertThat(response.headers().firstValue("Content-Type")).contains("image/png");
                assertThat(response.body()).as(icon).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
            }
        }
    }

    @Test
    void primaryNavigationContainsOnlyOneCalendarLinkOnIndexYearAndMonth() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            server.start();
            // 0085-FEAT: the month (reader) page has no site links; its bar holds calendar navigation.
            assertThat(get(server, "/reader/2026/09").body()).doesNotContain("aria-label=\"Primary navigation\"");
            for (String path : new String[] { "/reader/", "/reader/2026" }) {
                HttpResponse<String> page = get(server, path);
                assertThat(page.statusCode()).as("HTTP status for %s", path).isEqualTo(200);
                String primaryNavigation = page.body()
                        .split("<nav aria-label=\"Primary navigation\">", 2)[1]
                        .split("</nav>", 2)[0];
                assertThat(occurrences(primaryNavigation, ">Calendar</a>"))
                        .as("Calendar navigation link count for %s", path).isEqualTo(1);
                assertThat(primaryNavigation).contains("<a href=\"/reader\">Calendar</a>",
                        ">About</a>", ">Edit diaries</a>");
            }
        }
    }

    @Test
    void canonicalCalendarIndexYearMonthDayAndFragmentKeepSourceProvenance() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            server.start();
            HttpResponse<String> index = get(server, "/reader/");
            HttpResponse<String> year = get(server, "/reader/2026");
            HttpResponse<String> month = get(server, "/reader/2026/09");
            HttpResponse<String> day = get(server, "/reader/2026/09/01");
            HttpResponse<String> fragment = get(server, "/reader/2026/09/01/33");
            assertThat(index.statusCode()).isEqualTo(200);
            assertThat(index.body()).contains("href=\"/reader/2026\"").doesNotContain("Browse physical diaries");
            assertThat(year.statusCode()).isEqualTo(200);
            assertThat(year.body()).contains("href=\"/reader/2026/09\">September</a>")
                    .doesNotContain("href=\"/reader/2026/09\">September 2026</a>");
            assertThat(month.statusCode()).isEqualTo(200);
            assertThat(month.body()).contains("data-month-reader", "data-reader-fragment=\"33\"",
                    "data-page-id=\"22\"", "Original page", "Diary transcriptions for Tuesday 1 September 2026",
                    "tabindex=\"0\"", "role=\"region\"");
            // 0085-FEAT: the month page opens on its first day; other days are rows in the Month panel.
            assertThat(month.body()).doesNotContain("data-reader-fragment=\"34\"", "Back to full month",
                    "Open entry 33 in its individual view");
            assertThat(month.body()).containsPattern(
                    "(?s)class=\"month-day is-current\" href=\"/reader/2026/09/01\" aria-current=\"date\">.*?A diary entry</span>");
            assertThat(month.body()).containsPattern(
                    "(?s)class=\"month-day\" href=\"/reader/2026/09/02\">.*?A later entry</span>");
            assertThat(month.body()).doesNotContain("alert(1)</span>");
            assertThat(day.statusCode()).isEqualTo(200);
            // 0085-FEAT: the bar links up to the year (the month itself is the Month panel).
            // 0085-FEAT: the day is not shown in the bar; a hidden heading names it.
            assertThat(day.body()).contains("<h1 class=\"visually-hidden\">Tuesday 1 September 2026</h1>")
                    .doesNotContain("reader-bar__date");
            assertThat(day.body()).contains("data-reader-fragment=\"33\"", "href=\"/reader/2026\" aria-label=\"Up to 2026\"")
                    .doesNotContain("data-reader-fragment=\"34\"");
            // 0085-FEAT: day navigation is in the bar only (no buttons at the end of the day).
            assertThat(day.body()).contains("href=\"/reader/2026/08/31\" aria-label=\"Previous day, Monday 31 August\"",
                    "href=\"/reader/2026/09/02\" aria-label=\"Next day, Wednesday 2 September\"")
                    .doesNotContain("data-previous-day", "data-next-day");
            assertThat(fragment.statusCode()).isEqualTo(200);
            assertThat(fragment.body()).containsPattern("(?s)data-reader-fragment=\"33\".*?aria-current=\"true\"");
            assertThat(month.body()).contains("data-fragment-url=\"/reader/2026/09/01/33\"",
                    "data-calendar-month-view=\"false\"");
            assertThat(day.body()).contains("data-calendar-month-view=\"false\"");
        }
    }

    @Test
    void showAllCataloguesEveryMarqueeOnThePhysicalPageAcrossCalendarMonths() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            server.start();
            HttpResponse<String> day = get(server, "/reader/2026/09/01/33");
            assertThat(day.statusCode()).isEqualTo(200);
            // 0085-FEAT: "Show all" is an on/off switch in the menu; there is no footer.
            assertThat(day.body()).doesNotContain("reader-footer", "data-viewer-action=\"zoom-in\"");
            assertThat(day.body()).containsPattern("role=\"switch\" data-viewer-action=\"toggle-display\"");
            assertThat(day.body()).contains("Show all marquees", "Fit page", "Fit selection",
                    "rel=\"prev\" href=\"/reader/2026/08\" aria-label=\"Previous month, August 2026\"",
                    "href=\"/reader/2026/08/31\" aria-label=\"Previous day, Monday 31 August\"",
                    "href=\"/reader/2026\" aria-label=\"Up to 2026\"",
                    "data-page-marquee=\"33\"", "data-page-marquee=\"32\"",
                    "data-fragment-url=\"/reader/2026/08/31/32\"");
            assertThat(day.body()).doesNotContain("Use highlight style", "Use focus style");
            assertThat(day.body()).doesNotContain("data-page-marquee=\"34\"");
            assertThat(day.body()).doesNotContain("data-reader-fragment=\"32\"");
        }
    }

    @Test
    void sameDayAcrossPhysicalDiariesUsesHistoricalDateAndSwitchesSourceScans() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            projection.accept(new ProjectionEvent.UpsertDiary(new com.rsmaxwell.diaries.web.model.DiaryItem(
                    85, 0, "Second volume", new java.math.BigDecimal("2")))).join();
            projection.accept(new ProjectionEvent.UpsertPage(new com.rsmaxwell.diaries.web.model.PageItem(
                    86, 0, 85, "second page", java.math.BigDecimal.ONE, "jpg", 1000, 1000))).join();
            projection.accept(new ProjectionEvent.UpsertFragment(new FragmentItem(
                    87, 0, 2026, 9, 1, java.math.BigDecimal.ONE, "<p>Second volume entry</p>",
                    86L, null, null))).join();
            server.start();
            HttpResponse<String> day = get(server, "/reader/2026/09/01");
            assertThat(day.statusCode()).isEqualTo(200);
            assertThat(day.body()).contains("data-reader-fragment=\"33\"", "data-reader-fragment=\"87\"",
                    "Second volume entry", "Second volume", "data-page-id=\"86\"",
                    "data-fragment-url=\"/reader/2026/09/01/87\"");
            HttpResponse<String> single = get(server, "/reader/2026/09/01/87");
            assertThat(single.statusCode()).isEqualTo(200);
            // 0085-FEAT: a fragment URL shows its whole day with that fragment selected.
            assertThat(single.body()).contains("data-reader-fragment=\"87\"", "Second volume entry",
                    "data-reader-fragment=\"33\"", "data-calendar-month-view=\"false\"")
                    .containsPattern("(?s)data-reader-fragment=\"87\"[^>]*?aria-current=\"true\"")
                    .doesNotContain("Back to full month");
            assertThat(get(server, "/reader/2026/09/02/87").statusCode()).isEqualTo(404);
        }
    }

    @Test
    void annualOnlyYearsAndMultipleYearOwnedFragmentsDoNotInventDayOrPhysicalDiary() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            projection.accept(new ProjectionEvent.UpsertFragment(new FragmentItem(
                    88, 0, 2026, null, null, java.math.BigDecimal.ONE, "<p>Year preamble</p>",
                    null, null, null, null, null,
                    com.rsmaxwell.diaries.web.model.FragmentPlacement.PREAMBLE))).join();
            projection.accept(new ProjectionEvent.UpsertFragment(new FragmentItem(
                    89, 0, 2027, null, null, java.math.BigDecimal.ONE, "<p>Annual-only</p>",
                    null, null, null, null, null,
                    com.rsmaxwell.diaries.web.model.FragmentPlacement.EPILOGUE))).join();
            server.start();
            assertThat(get(server, "/reader/").body()).contains("/reader/2027");
            assertThat(get(server, "/reader/2026").body())
                    .contains("class=\"card-link\" href=\"/reader/2026/preamble\">Preamble</a>")
                    .doesNotContain("/reader/2026/epilogue");
            assertThat(get(server, "/reader/2027").body())
                    .contains("class=\"card-link\" href=\"/reader/2027/epilogue\">Epilogue</a>")
                    .doesNotContain("/reader/2027/preamble");
            assertThat(get(server, "/reader/2026/preamble").body()).contains("Year preamble", "fragment-88");
            // 0085-FEAT: the year is the bar title, with ‹ ↑ › year navigation; no breadcrumbs or footer.
            String year2026 = get(server, "/reader/2026").body();
            assertThat(year2026).contains("<h1 class=\"site-title\">2026</h1>",
                    "href=\"/reader/2027\" aria-label=\"Next year, 2027\"",
                    "href=\"/reader\" aria-label=\"Up to calendar years\"", "card-list card-list--grid",
                    "<span class=\"card-link is-disabled\" aria-disabled=\"true\">Epilogue</span>")
                    .doesNotContain("<h2>Months</h2>")
                    .doesNotContain("Previous year", "class=\"breadcrumbs\"", "site-footer", "Historical entry year");
            assertThat(get(server, "/reader/2027").body()).contains("aria-label=\"Previous year, 2026\"")
                    .doesNotContain("Next year");
            assertThat(get(server, "/reader/2026/preamble").body())
                    .contains("<h1 class=\"site-title\">2026<span class=\"visually-hidden\"> Preamble</span></h1>",
                            "href=\"/reader/2026\" aria-label=\"Up to 2026\"")
                    .doesNotContain("class=\"breadcrumbs\"", "Historical year", "site-footer");
            assertThat(get(server, "/reader/").body()).contains("card-list card-list--columns")
                    .doesNotContain("Calendar archive", "site-footer");
            // 0085-FEAT: all twelve months shown; months without entries disabled.
            assertThat(year2026).contains("<span class=\"card-link is-disabled\" aria-disabled=\"true\">January</span>",
                    "<span class=\"card-link is-disabled\" aria-disabled=\"true\">December</span>")
                    .doesNotContain("href=\"/reader/2026/01\"");
            assertThat(get(server, "/reader/2027/epilogue").body()).contains("Annual-only");
            assertThat(get(server, "/reader/2026/09").body()).doesNotContain("Year preamble");
            assertThat(get(server, "/reader/2027/01").statusCode()).isEqualTo(404);
            assertThat(get(server, "/reader/fragments/89").headers().firstValue("Location"))
                    .contains("/reader/2027/epilogue#fragment-89");
        }
    }

    @Test
    void crossingPhysicalBoundaryIn1830KeepsMonthNavigationContinuous() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            projection.accept(new ProjectionEvent.UpsertFragment(new FragmentItem(
                    183001, 0, 1830, 1, 31, java.math.BigDecimal.ONE, "<p>January 1830</p>",
                    22L, null, null))).join();
            projection.accept(new ProjectionEvent.UpsertDiary(new com.rsmaxwell.diaries.web.model.DiaryItem(
                    1830, 0, "Diary 1830", java.math.BigDecimal.TEN))).join();
            projection.accept(new ProjectionEvent.UpsertPage(new com.rsmaxwell.diaries.web.model.PageItem(
                    183002, 0, 1830, "February page", java.math.BigDecimal.ONE, "jpg", 1000, 1000))).join();
            projection.accept(new ProjectionEvent.UpsertFragment(new FragmentItem(
                    183003, 0, 1830, 2, 1, java.math.BigDecimal.ONE, "<p>February 1830</p>",
                    183002L, null, null))).join();
            server.start();
            HttpResponse<String> january = get(server, "/reader/1830/01");
            HttpResponse<String> february = get(server, "/reader/1830/02");
            assertThat(january.body()).contains("January 1830", "rel=\"next\" href=\"/reader/1830/02\"");
            assertThat(february.body()).contains("February 1830", "Diary 1830", "February page",
                    "rel=\"prev\" href=\"/reader/1830/01\"");
        }
    }

    @Test
    void legacyLinksRedirectButAmbiguousSourcePagesRemainProvenanceViews() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            server.start();
            assertThat(get(server, "/reader/diaries").headers().firstValue("Location"))
                    .contains("/reader");
            assertThat(get(server, "/reader/diaries/11/2026/09").headers().firstValue("Location"))
                    .contains("/reader/2026/09");
            assertThat(get(server, "/reader/diaries/11/2026/09?fragment=33").headers().firstValue("Location"))
                    .contains("/reader/2026/09/01/33");
            assertThat(get(server, "/reader/fragments/33").headers().firstValue("Location"))
                    .contains("/reader/2026/09/01/33");
            assertThat(get(server, "/reader/diaries/11/pages/22").statusCode()).isEqualTo(200);
            assertThat(get(server, "/reader/source/11/22").statusCode()).isEqualTo(200);
        }
    }

    @Test
    void imageAndMarqueeRemainSafeAndSourceIdRemainsAvailable() throws Exception {
        try (ProjectionService projection = TestData.readyMixedMediaProjection(); WebServer server = server(projection)) {
            server.start();
            HttpResponse<String> month = get(server, "/reader/2026/09/03/35");
            assertThat(month.statusCode()).isEqualTo(200);
            assertThat(month.body()).contains("Shared image one", "data-has-marquee=\"true\"",
                    "fragment-media__fallback", "data-page-id=\"22\"")
                    .doesNotContain("Show on source page", "fragment-provenance");
            assertThat(month.body()).contains("href=\"https://maps.example.test/a?x=1&amp;y=2#selection\"");
            assertThat(month.body()).doesNotContain("href=\"javascript:alert(1)\"");
        }
    }

    @Test
    void readOnlyAndInvalidCalendarPathsRetainHttpContracts() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            server.start();
            HttpResponse<String> response = get(server, "/reader/2026/09");
            HttpResponse<String> head = send(server, "/reader/2026/09", "HEAD", null, null);
            HttpResponse<String> conditional = send(server, "/reader/2026/09", "GET", "If-None-Match",
                    response.headers().firstValue("ETag").orElseThrow());
            HttpResponse<String> post = send(server, "/reader/2026/09", "POST", null, null);
            assertThat(head.statusCode()).isEqualTo(200);
            assertThat(head.body()).isEmpty();
            assertThat(conditional.statusCode()).isEqualTo(304);
            assertThat(post.statusCode()).isEqualTo(405);
            assertThat(post.headers().firstValue("Allow")).contains("GET, HEAD");
            assertThat(get(server, "/reader/2025/01").statusCode()).isEqualTo(404);
            assertThat(get(server, "/reader/2026/13").statusCode()).isEqualTo(404);
            assertThat(get(server, "/reader/2026/02/30").statusCode()).isEqualTo(404);
            assertThat(get(server, "/reader/2026/09/01/999").statusCode()).isEqualTo(404);
            assertThat(response.headers().firstValue("Content-Security-Policy"))
                    .hasValueSatisfying(value -> assertThat(value).doesNotContain("unsafe-inline"));
        }
    }


    @Test
    void servesTheLastCompleteSnapshotWhileANewReplayIsPending() throws Exception {
        // 0094-DEF: a withdrawn manifest (e.g. Responder restart) no longer takes the pages offline.
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            server.start();
            projection.acceptManifest(null).join();
            assertThat(projection.status().ready()).isFalse();
            assertThat(get(server, "/reader/health/ready").statusCode()).isEqualTo(503);
            HttpResponse<String> page = get(server, "/reader/2026/09");
            assertThat(page.statusCode()).isEqualTo(200);
            assertThat(page.body()).doesNotContain("projection is synchronising");
        }
    }

    @Test
    void distinguishesProcessLivenessFromProjectionReadiness() throws Exception {
        try (ProjectionService projection = new ProjectionService(Duration.ofSeconds(2));
                WebServer server = server(projection)) {
            server.start();
            HttpResponse<String> live = get(server, "/reader/health/live");
            HttpResponse<String> ready = get(server, "/reader/health/ready");
            HttpResponse<String> content = get(server, "/reader/");
            assertThat(live.statusCode()).isEqualTo(200);
            assertThat(live.body()).contains("\"status\":\"UP\"");
            assertThat(ready.statusCode()).isEqualTo(503);
            assertThat(ready.body()).contains("\"relationships\"", "\"fragmentsWithoutPageId\"", "\"images\":0");
            assertThat(content.statusCode()).isEqualTo(503);
            assertThat(content.headers().firstValue("Retry-After")).contains("3");
            assertThat(content.body()).contains("projection is synchronising");
            assertThat(content.body()).doesNotContain("broker", "password", "mqtt.host");
        }
    }

    @Test
    void readinessReportsProjectedImageCount() throws Exception {
        try (ProjectionService projection = TestData.readyProjection(); WebServer server = server(projection)) {
            projection.accept(new ProjectionEvent.UpsertImage(new ImageItem(
                    60, 0, "maps/image.png", "image/png", "image.png",
                    1600, 900, "ab".repeat(32), "caption", "alt"))).join();
            server.start();

            HttpResponse<String> ready = get(server, "/reader/health/ready");

            assertThat(ready.statusCode()).isEqualTo(200);
            assertThat(ready.body()).contains("\"status\":\"UP\"", "\"images\":1");
        }
    }

    @Test
    void suppliesOneTypedMediaViewForMonthAndSourceRendering() {
        try (ProjectionService projection = TestData.readyMixedMediaProjection(); WebServer server = server(projection)) {
            Map<String, Object> marquee = server.fragmentMediaView(
                    projection.snapshot().resolveFragment(33).orElseThrow());
            Map<String, Object> first = server.fragmentMediaView(
                    projection.snapshot().resolveFragment(35).orElseThrow());
            Map<String, Object> second = server.fragmentMediaView(
                    projection.snapshot().resolveFragment(36).orElseThrow());
            Map<String, Object> missing = server.fragmentMediaView(
                    projection.snapshot().resolveFragment(37).orElseThrow());
            Map<String, Object> unknown = server.fragmentMediaView(
                    projection.snapshot().resolveFragment(38).orElseThrow());
            Map<String, Object> noSelection = server.fragmentMediaView(
                    projection.snapshot().resolveFragment(39).orElseThrow());
            Map<String, Object> invalid = server.fragmentMediaView(
                    projection.snapshot().resolveFragment(40).orElseThrow());

            assertThat(marquee).containsEntry("hasImage", false)
                    .containsEntry("mediaState", "NOT_APPLICABLE")
                    .containsEntry("hasMarquee", true)
                    .containsEntry("mediaUrl", null)
                    .containsEntry("mediaUnavailableText", null);
            assertThat(first).containsEntry("hasImage", true)
                    .containsEntry("mediaState", "AVAILABLE")
                    .containsEntry("hasMarquee", true)
                    .containsEntry("imageLinkUrl", "https://maps.example.test/a?x=1&y=2#selection")
                    .containsEntry("mediaUrl",
                            "https://content.example.test/files/diary-2026/images/shared%20detail%20%2B%23%3F.png")
                    .containsEntry("mediaAltText", "Map <east> & west")
                    .containsEntry("mediaCaption", "Shared <caption> & detail")
                    .containsEntry("mediaWidth", 1600)
                    .containsEntry("mediaHeight", 900)
                    .containsEntry("mediaUnavailableText", null);
            assertThat(second).containsEntry("mediaUrl", first.get("mediaUrl"))
                    .containsEntry("mediaCaption", first.get("mediaCaption"))
                    .containsEntry("imageLinkUrl", null);
            assertThat(missing).containsEntry("hasImage", true)
                    .containsEntry("mediaState", "MISSING_METADATA")
                    .containsEntry("hasMarquee", false)
                    .containsEntry("mediaUrl", null)
                    .containsEntry("mediaUnavailableText", "Image unavailable");
            // 0093-CHG: a fragment without an Image simply has no media block.
            assertThat(unknown).containsEntry("hasImage", false)
                    .containsEntry("mediaState", "NOT_APPLICABLE")
                    .containsEntry("hasMarquee", false)
                    .containsEntry("mediaUrl", null)
                    .containsEntry("mediaUnavailableText", null);
            assertThat(noSelection).containsEntry("hasImage", false)
                    .containsEntry("mediaState", "NOT_APPLICABLE")
                    .containsEntry("mediaUrl", null)
                    .containsEntry("mediaUnavailableText", null);
            assertThat(invalid).containsEntry("hasImage", true)
                    .containsEntry("mediaState", "INVALID_METADATA")
                    .containsEntry("hasMarquee", false)
                    .containsEntry("mediaUrl", null)
                    .containsEntry("mediaUnavailableText", "Image unavailable");
        }
    }

    private static void assertAppearsInOrder(String text, String... needles) {
        int previous = -1;
        for (String needle : needles) {
            int current = text.indexOf(needle, previous + 1);
            assertThat(current).as("expected %s after index %s", needle, previous).isGreaterThan(previous);
            previous = current;
        }
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    private WebServer server(ProjectionService projection) {
        return new WebServer(TestData.config("/reader"), projection,
                new BuildInfo("diaries-reader", "test", "build", "date", "commit", "branch", "url"));
    }

    private HttpResponse<String> get(WebServer server, String path) throws Exception {
        return send(server, path, "GET", null, null);
    }

    private HttpResponse<String> send(WebServer server, String path, String method,
            String header, String value) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + server.port() + path)).timeout(Duration.ofSeconds(5));
        if (header != null) request.header(header, value);
        request.method(method, HttpRequest.BodyPublishers.noBody());
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
