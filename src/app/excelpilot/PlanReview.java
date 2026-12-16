package app.excelpilot;

import java.util.List;

/** Produces bounded review pages without constructing one huge preview string. */
final class PlanReview {
    static final int PAGE_SIZE = 60;
    private PlanReview() {}
    static int pageCount(EntryPlan plan) { return (plan.allCells().size() + PAGE_SIZE - 1) / PAGE_SIZE; }
    static String page(EntryPlan plan, String intro, int page) {
        List<EntryPlan.Cell> cells = plan.allCells(); List<List<EntryPlan.Move>> gaps = plan.gaps();
        int count = pageCount(plan);
        if (page < 0 || page >= count) throw new IllegalArgumentException("Invalid review page.");
        StringBuilder text = new StringBuilder(intro);
        text.append("\n\nReview page ").append(page + 1).append(" of ").append(count)
                .append(". Planned cells and navigation:\n");
        int start = page * PAGE_SIZE, end = Math.min(cells.size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            EntryPlan.Cell cell = cells.get(i);
            text.append(cell.ref).append(" [").append(cell.kind).append("]: ").append(cell.typed()).append("\n");
            if (i < gaps.size()) for (EntryPlan.Move move : gaps.get(i)) text.append("  → ").append(move).append("\n");
        }
        if (end == cells.size()) text.append("  → Enter (commit last cell)\n");
        text.append("\nSelect the worksheet and start cell yourself. ExcelPilot cannot see Excel or verify focus or contents. "
                + "Values may be overwritten; stopping cannot undo. Formulas are not calculated by this app. "
                + "Nothing is sent until you press Start in the keyboard.");
        return text.toString();
    }
}
