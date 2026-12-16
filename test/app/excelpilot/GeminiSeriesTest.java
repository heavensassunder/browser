package app.excelpilot;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Deterministic fake requests; never calls Gemini or uses a real key. */
final class GeminiSeriesTest {
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    static TableModel batch(String heading, int count, char character) {
        TableModel model = new TableModel(); model.headings.set(0, heading);
        while (model.values.size() < count) model.addRow();
        StringBuilder value = new StringBuilder(); for (int i = 0; i < 200; i++) value.append(character);
        for (List<String> row : model.values) row.set(0, value.toString());
        return model;
    }
    public static void main(String[] args) throws Exception {
        for (int hours : new int[]{2, 5}) {
            AtomicInteger calls = new AtomicInteger();
            GeminiSeries.Result result = GeminiSeries.run((heads, rows, n) -> {
                check(n == calls.incrementAndGet(), "one request per batch");
                if (n > 1) check(heads.size() == 1 && heads.get(0).equals("Item") && rows == (n - 1) * 40, "consistent batch metadata");
                return batch("Item", 40, (char)('a' + n));
            }, hours * 3600000L, 2, false, false, (n, rows, ms) -> {}, () -> false);
            check(result.reached && result.estimatedMs >= hours * 3600000L, "requested duration reached");
            check(result.requests == calls.get() && result.requests > 1 && result.requests <= GeminiSeries.MAX_REQUESTS, "multiple bounded requests");
            check(result.table.values.size() == result.requests * 40, "all rows retained");
        }
        AtomicInteger calls = new AtomicInteger();
        GeminiSeries.Result changed = GeminiSeries.run((heads, rows, n) -> {
            calls.incrementAndGet(); return batch(n == 1 ? "Item" : "Different", 1, 'a');
        }, 18000000L, 2, false, false, (n,r,ms) -> {}, () -> false);
        check(!changed.reached && changed.table.values.size() == 1 && calls.get() == 2 && changed.reason.contains("headings"), "changed headings don't corrupt earlier rows");
        GeminiSeries.Result oversized = GeminiSeries.run((heads, rows, n) -> batch("Item", n == 1 ? 1 : 101, 'a'),
                18000000L, 2, false, false, (n,r,ms) -> {}, () -> false);
        check(!oversized.reached && oversized.table.values.size() == 1 && oversized.reason.contains("too many"), "overlarge later batch is not added");
        GeminiSeries.Result broken = GeminiSeries.run((heads, rows, n) -> {
            TableModel candidate = batch("Item", 1, 'a');
            if (n == 2) candidate.values.get(0).set(0, "=unmarked");
            return candidate;
        }, 18000000L, 2, false, false, (n,r,ms) -> {}, () -> false);
        check(!broken.reached && broken.table.values.size() == 1, "invalid later batch never alters completed data");
        AtomicBoolean cancelled = new AtomicBoolean();
        GeminiSeries.Result stopped = GeminiSeries.run((heads, rows, n) -> {
            if (n == 2) cancelled.set(true);
            return batch("Item", 1, 'a');
        }, 18000000L, 2, false, false, (n,r,ms) -> {}, cancelled::get);
        check(!stopped.reached && stopped.table.values.size() == 1 && stopped.requests == 2 && stopped.reason.contains("Stopped"), "cancel retains only completed earlier batches");
        AtomicInteger errors = new AtomicInteger();
        GeminiSeries.Result failed = GeminiSeries.run((heads, rows, n) -> {
            errors.incrementAndGet(); if (n == 2) throw new GeminiClient.Failure("Gemini rate limit reached.");
            return batch("Item", 1, 'a');
        }, 18000000L, 2, false, false, (n,r,ms) -> {}, () -> false);
        check(!failed.reached && failed.table.values.size() == 1 && errors.get() == 2 && failed.reason.contains("rate limit"), "no retry and partial draft offered");
        GeminiSeries.Result bound = GeminiSeries.run((heads,rows,n) -> batch("Item", 1, 'a'),
                12L*3600000, 3.5, false, false, (n,r,ms) -> {}, () -> false);
        check(!bound.reached && bound.requests == GeminiSeries.MAX_REQUESTS && bound.reason.contains("30-request"), "request cap reported");
        GeminiSeries.Result noRows = GeminiSeries.run((heads, rows, n) -> { throw new AssertionError("should not fetch"); },
                7200000L, 2, false, false, (n,r,ms) -> {}, () -> true);
        check(noRows.table == null && noRows.requests == 0, "pre-cancel sends no request");
        System.out.println("Passed: duration-targeted Gemini batches, consistency, cancellation and limits");
    }
}
