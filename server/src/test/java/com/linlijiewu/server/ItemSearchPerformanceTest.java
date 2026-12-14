package com.linlijiewu.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * 第 5 周性能测试：1000 件物品的附近检索。
 * 以校园中心为圆心、6 km 内按面积均匀撒 1000 件（固定随机种子，10% 为已预约），
 * 覆盖发现页与浏览页实际会发的几类查询：不同半径、关键词、分类、多状态、深分页、无结果。
 * 每类先预热再测 50 次（MockMvc，含控制器、SQL、距离计算、排序分页与 JSON，不含网络），
 * 同时逐条核对总数、排序和分页结果与 Java 按同一公式算出的期望一致。
 * 结果写到 target/perf/item-search-1000.md，数字记入第 5 周记录。
 * 使用独立的 H2 库，避免其他测试在同一坐标附近发布的物品影响总数。
 */
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:perf1000;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
class ItemSearchPerformanceTest extends BorrowTestSupport {
    private static final int ITEMS = 1000;
    private static final int WARMUP = 10;
    private static final int RUNS = 50;
    /** 宽松阈值（实测 p95 约 1～4 ms）：只拦截数量级的退化，不同机器上都不应误报。 */
    private static final long P95_LIMIT_MS = 500;
    private static final double CENTER_LAT = 30.5123456;
    private static final double CENTER_LNG = 114.4123456;
    private static final double EARTH_RADIUS = 6371008.8;
    private static final String[] CATEGORIES = {"TOOL", "LUGGAGE", "CAMPING", "SPORTS", "ELECTRONICS", "BOOK", "OTHER"};

    private record Seed(long id, String title, String category, String status, double lat, double lng) { }

    private record Expected(long id, int distanceM) { }

    private record Stats(String name, String query, long total, double p50, double p95, double max) { }

    @Test
    void nearbySearchStaysFastAndExactWith1000Items() throws Exception {
        List<Seed> seeds = seed();
        List<Stats> results = new ArrayList<>();

        for (int radius : new int[]{500, 1000, 3000, 5000, 10000}) {
            results.add(measure("半径 " + radius + " m，第 1 页 50 条", "radius=" + radius + "&page=1&size=50",
                    seeds, radius, Set.of("AVAILABLE"), null, null, 1, 50));
        }
        results.add(measure("关键词“帐篷”，3 km", "radius=3000&keyword=帐篷&page=1&size=20",
                seeds, 3000, Set.of("AVAILABLE"), null, "帐篷", 1, 20));
        results.add(measure("分类 TOOL，3 km", "radius=3000&category=TOOL&page=1&size=20",
                seeds, 3000, Set.of("AVAILABLE"), "TOOL", null, 1, 20));
        results.add(measure("可借 + 已预约，5 km", "radius=5000&status=AVAILABLE,RESERVED&page=1&size=50",
                seeds, 5000, Set.of("AVAILABLE", "RESERVED"), null, null, 1, 50));
        results.add(measure("深分页：10 km 第 18 页", "radius=10000&page=18&size=50",
                seeds, 10000, Set.of("AVAILABLE"), null, null, 18, 50));
        results.add(measure("无结果关键词，10 km", "radius=10000&keyword=不存在的物品&page=1&size=20",
                seeds, 10000, Set.of("AVAILABLE"), null, "不存在的物品", 1, 20));

        assertFullPaginationIsExact(seeds);
        report(results);
        for (Stats stats : results) {
            assertThat(stats.p95()).as(stats.name() + " p95 (ms)").isLessThan(P95_LIMIT_MS);
        }
    }

    /** 固定种子撒点；坐标按数据库 DECIMAL(10,7) 先舍入，期望值与服务端用同一份坐标计算。 */
    private List<Seed> seed() throws Exception {
        Account owner = account();
        Random random = new Random(20261214L);
        List<Object[]> rows = new ArrayList<>();
        List<String[]> meta = new ArrayList<>();
        for (int i = 0; i < ITEMS; i++) {
            double r = 6000 * Math.sqrt(random.nextDouble());
            double theta = random.nextDouble() * 2 * Math.PI;
            double lat = round7(CENTER_LAT + Math.toDegrees(r * Math.cos(theta) / EARTH_RADIUS));
            double lng = round7(CENTER_LNG + Math.toDegrees(r * Math.sin(theta)
                    / (EARTH_RADIUS * Math.cos(Math.toRadians(CENTER_LAT)))));
            String category = CATEGORIES[i % CATEGORIES.length];
            String status = i % 10 == 0 ? "RESERVED" : "AVAILABLE";
            String title = (i % 5 == 0 ? "【测试】帐篷 " : "【测试】物品 ") + i;
            rows.add(new Object[]{owner.id(), title, category, lat, lng, "【测试】交接点 " + i, status});
            meta.add(new String[]{title, category, status, Double.toString(lat), Double.toString(lng)});
        }
        jdbc.batchUpdate("INSERT INTO items (owner_id, title, category, description, pickup_lat, pickup_lng, pickup_label, status)"
                + " VALUES (?, ?, ?, '', ?, ?, ?, ?)", rows);
        Map<String, Long> ids = new HashMap<>();
        jdbc.query("SELECT id, pickup_label FROM items WHERE owner_id = ?",
                rs -> { ids.put(rs.getString("pickup_label"), rs.getLong("id")); }, owner.id());
        assertThat(ids).hasSize(ITEMS);
        List<Seed> seeds = new ArrayList<>();
        for (int i = 0; i < ITEMS; i++) {
            String[] m = meta.get(i);
            seeds.add(new Seed(ids.get("【测试】交接点 " + i), m[0], m[1], m[2], Double.parseDouble(m[3]), Double.parseDouble(m[4])));
        }
        return seeds;
    }

    private Stats measure(String name, String query, List<Seed> seeds, int radius, Set<String> statuses,
                          String category, String keyword, int page, int size) throws Exception {
        String uri = "/api/items?lat=" + CENTER_LAT + "&lng=" + CENTER_LNG + "&" + query;
        List<Expected> expected = expected(seeds, radius, statuses, category, keyword);
        for (int i = 0; i < WARMUP; i++) {
            read(uri, null).andExpect(status().isOk());
        }
        long[] nanos = new long[RUNS];
        JsonNode data = null;
        for (int i = 0; i < RUNS; i++) {
            long start = System.nanoTime();
            var result = read(uri, null).andExpect(status().isOk()).andReturn();
            nanos[i] = System.nanoTime() - start;
            data = json.readTree(result.getResponse().getContentAsByteArray()).path("data");
        }
        assertThat(data.path("total").asLong()).as(name + " total").isEqualTo(expected.size());
        List<Expected> pageExpected = expected.stream().skip((long) (page - 1) * size).limit(size).toList();
        List<Expected> actual = new ArrayList<>();
        data.path("list").forEach(node -> actual.add(new Expected(node.path("id").asLong(), node.path("distanceM").asInt())));
        assertThat(actual).as(name + " page").containsExactlyElementsOf(pageExpected);
        Arrays.sort(nanos);
        return new Stats(name, query, expected.size(), ms(nanos[RUNS / 2]),
                ms(nanos[(int) Math.ceil(RUNS * 0.95) - 1]), ms(nanos[RUNS - 1]));
    }

    /** 10 km 内全部可借物品逐页翻完：不重不漏，顺序与期望完全一致。 */
    private void assertFullPaginationIsExact(List<Seed> seeds) throws Exception {
        List<Expected> expected = expected(seeds, 10000, Set.of("AVAILABLE"), null, null);
        List<Long> seen = new ArrayList<>();
        for (int page = 1; ; page++) {
            JsonNode data = json.readTree(read("/api/items?lat=" + CENTER_LAT + "&lng=" + CENTER_LNG
                    + "&radius=10000&size=50&page=" + page, null).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray()).path("data");
            if (data.path("list").isEmpty()) {
                break;
            }
            data.path("list").forEach(node -> seen.add(node.path("id").asLong()));
        }
        assertThat(seen).containsExactlyElementsOf(expected.stream().map(Expected::id).toList());
    }

    private static List<Expected> expected(List<Seed> seeds, int radius, Set<String> statuses, String category, String keyword) {
        return seeds.stream()
                .filter(s -> statuses.contains(s.status()))
                .filter(s -> category == null || category.equals(s.category()))
                .filter(s -> keyword == null || s.title().toLowerCase().contains(keyword.toLowerCase()))
                .map(s -> new Object[]{s, distance(CENTER_LAT, CENTER_LNG, s.lat(), s.lng())})
                .filter(pair -> (double) pair[1] <= radius)
                .map(pair -> new Expected(((Seed) pair[0]).id(), (int) Math.round((double) pair[1])))
                .sorted(Comparator.comparingInt(Expected::distanceM).thenComparingLong(Expected::id))
                .toList();
    }

    /** 与 ItemSearchService 相同的半正矢公式。 */
    private static double distance(double lat, double lng, double otherLat, double otherLng) {
        double a = Math.pow(Math.sin(Math.toRadians(otherLat - lat) / 2), 2)
                + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(otherLat))
                * Math.pow(Math.sin(Math.toRadians(otherLng - lng) / 2), 2);
        return 2 * EARTH_RADIUS * Math.asin(Math.sqrt(Math.min(1, a)));
    }

    private static double round7(double value) {
        return BigDecimal.valueOf(value).setScale(7, RoundingMode.HALF_UP).doubleValue();
    }

    private static double ms(long nanos) {
        return Math.round(nanos / 10_000.0) / 100.0;
    }

    private static void report(List<Stats> results) throws Exception {
        StringBuilder text = new StringBuilder("| 场景 | 命中总数 | p50 (ms) | p95 (ms) | 最大 (ms) |\n| --- | --- | --- | --- | --- |\n");
        for (Stats s : results) {
            text.append(String.format("| %s | %d | %.2f | %.2f | %.2f |%n", s.name(), s.total(), s.p50(), s.p95(), s.max()));
        }
        System.out.println("\n[1000 条附近检索性能]\n" + text);
        Path out = Path.of("target", "perf", "item-search-1000.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, text.toString(), StandardCharsets.UTF_8);
    }
}
