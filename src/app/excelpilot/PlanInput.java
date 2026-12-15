package app.excelpilot;

import java.util.ArrayList;
import java.util.List;

/** Parser for the plain-text editor. Values are never silently trimmed. */
final class PlanInput {
    private PlanInput() {}

    static EntryPlan build(String sheet, String start, String headings, String input, boolean multiVerified) {
        List<String> header = split(headings);
        for (String value : header) if (value.trim().isEmpty())
            throw new IllegalArgumentException("Every heading must be non-empty.");
        if (header.size() > 1 && !multiVerified)
            throw new IllegalArgumentException("Multi-column entry is locked until the complete row-transition test is confirmed in Navigation settings.");
        List<List<String>> rows = new ArrayList<>();
        List<List<EntryPlan.Kind>> kinds = new ArrayList<>();
        if (!input.isEmpty()) for (String line : input.split("\\n", -1)) {
            List<String> fields = split(line);
            List<String> values = new ArrayList<>();
            List<EntryPlan.Kind> rowKinds = new ArrayList<>();
            for (String field : fields) {
                if (field.trim().isEmpty()) throw new IllegalArgumentException("Empty cells are not supported; remove blank lines and values.");
                boolean formula = field.startsWith("FORMULA:");
                String value = formula ? field.substring(8) : field.startsWith("TEXT:") ? field.substring(5) : field;
                if (value.isEmpty()) throw new IllegalArgumentException("A cell has no value.");
                values.add(value);
                rowKinds.add(formula ? EntryPlan.Kind.FORMULA : EntryPlan.Kind.TEXT);
            }
            rows.add(values); kinds.add(rowKinds);
        }
        return EntryPlan.build(sheet, start, header.size() > 1 ? KeyNav.REAL_KEYS : KeyNav.SINGLE_COLUMN,
                header, rows, kinds);
    }

    /** A backslash escapes a pipe or another backslash; other backslashes are literal. */
    static List<String> split(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '\\' && i + 1 < line.length() && (line.charAt(i + 1) == '|' || line.charAt(i + 1) == '\\')) {
                value.append(line.charAt(++i));
            } else if (ch == '|') {
                fields.add(value.toString()); value.setLength(0);
            } else value.append(ch);
        }
        fields.add(value.toString());
        return fields;
    }
}
