package app.excelpilot;

import java.util.ArrayList;
import java.util.List;

/** Validates and combines independently generated batches without sending any keyboard input. */
final class GeminiSeries {
    static final int MAX_REQUESTS = 30, MAX_BATCH_ROWS = 100, MAX_COLUMNS = 12;
    interface Source { TableModel fetch(List<String> headings, int existingRows, int batch) throws Exception; }
    interface Progress { void update(int nextBatch, int rows, long estimatedMs); }
    interface Cancelled { boolean get(); }
    static final class Result {
        final TableModel table; final long estimatedMs; final int requests; final boolean reached; final String reason;
        Result(TableModel table, long estimatedMs, int requests, boolean reached, String reason) {
            this.table = table; this.estimatedMs = estimatedMs; this.requests = requests; this.reached = reached; this.reason = reason;
        }
    }
    private GeminiSeries() {}
    static Result run(Source source, long targetMs, double pace, boolean breaks, boolean varied,
                      Progress progress, Cancelled cancelled) throws Exception {
        if (targetMs <= 0 || targetMs > 12L * 3600000 || !(pace >= 1 && pace <= 3.5))
            throw new IllegalArgumentException("Choose a duration up to 12 hours and a valid reference pace.");
        TableModel total = null; long estimated = 0; int requests = 0;
        for (int batchNo = 1; batchNo <= MAX_REQUESTS; batchNo++) {
            if (cancelled.get()) return new Result(total, estimated, requests, false, "Stopped at your request.");
            progress.update(batchNo, total == null ? 0 : total.values.size(), estimated);
            TableModel batch;
            try {
                requests++;
                batch = source.fetch(total == null ? null : new ArrayList<>(total.headings), total == null ? 0 : total.values.size(), batchNo);
                if (cancelled.get()) return new Result(total, estimated, requests, false, "Stopped at your request.");
                validateBatch(batch);
                if (total != null && !total.headings.equals(batch.headings))
                    throw new GeminiClient.Failure("Gemini changed the headings between batches, so the new batch was not added.");
                TableModel candidate = combine(total, batch);
                long candidateTime = TimingProfile.forPace(candidate.build("Sheet1", "A1", true), pace, breaks, varied).estimatedMs;
                total = candidate; estimated = candidateTime;
            } catch (Exception failure) {
                if (cancelled.get()) return new Result(total, estimated, requests, false, "Stopped at your request.");
                if (total == null) throw failure;
                String reason = failure instanceof GeminiClient.Failure ? failure.getMessage()
                        : "A request or validation failed. No incomplete batch was added.";
                return new Result(total, estimated, requests, false, reason);
            }
            if (estimated >= targetMs) return new Result(total, estimated, requests, true, "Target estimate reached.");
        }
        return new Result(total, estimated, requests, false, "Reached the 30-request safety limit before the requested time.");
    }
    private static void validateBatch(TableModel batch) throws Exception {
        if (batch == null || batch.headings.size() < 1 || batch.headings.size() > MAX_COLUMNS || batch.values.isEmpty() || batch.values.size() > MAX_BATCH_ROWS)
            throw new GeminiClient.Failure("A Gemini batch has too many columns or rows, or has no rows; it was not added.");
        batch.build("Sheet1", "A1", true);
    }
    private static TableModel combine(TableModel previous, TableModel batch) throws Exception {
        int rows = (previous == null ? 0 : previous.values.size()) + batch.values.size();
        if (rows > EntryPlan.MAX_ROWS || (long)(rows + 1) * batch.headings.size() > EntryPlan.MAX_CELLS)
            throw new GeminiClient.Failure("The table reached the worksheet size limit; the new batch was not added.");
        TableModel result = new TableModel(); result.removeRow();
        result.headings.clear(); result.headings.addAll(batch.headings);
        if (previous != null) append(result, previous);
        append(result, batch);
        return result;
    }
    private static void append(TableModel target, TableModel source) {
        for (int i = 0; i < source.values.size(); i++) {
            target.values.add(new ArrayList<>(source.values.get(i)));
            target.formulas.add(new ArrayList<>(source.formulas.get(i)));
        }
    }
}
