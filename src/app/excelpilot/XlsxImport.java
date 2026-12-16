package app.excelpilot;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/** Bounded, offline OOXML value import. It never evaluates formulas or opens external links. */
final class XlsxImport {
    private static final int MAX_COMPRESSED = 128 * 1024 * 1024;
    private static final int MAX_UNCOMPRESSED = 512 * 1024 * 1024;
    private static final int MAX_PART = 32 * 1024 * 1024;
    private static final int MAX_ENTRIES = 20000;
    private XlsxImport() {}

    static final class Sheet {
        final String name, path, state;
        Sheet(String name, String path, String state) { this.name = name; this.path = path; this.state = state; }
    }
    interface Source { InputStream open() throws IOException; }
    static final class Workbook {
        final List<Sheet> sheets;
        private final Source source;
        Workbook(List<Sheet> sheets, Source source) { this.sheets = sheets; this.source = source; }
        Result readSheet(int index) throws Exception {
            if (index < 0 || index >= sheets.size()) throw new IOException("Select a worksheet.");
            Sheet sheet = sheets.get(index);
            Map<String, byte[]> parts = readParts(source, sheet.path);
            List<String> strings = readSharedStrings(parts.get("xl/sharedStrings.xml"));
            byte[] xml = parts.get(sheet.path);
            if (xml == null) throw new IOException("Worksheet data is missing from this file.");
            SheetReader reader = new SheetReader(strings);
            parse(xml, reader);
            return reader.result(sheet.name);
        }
    }
    static final class Result {
        final String sheetName, startRef;
        final TableModel table;
        final int blankCells;
        final boolean merged;
        Result(String sheetName, String startRef, TableModel table, int blankCells, boolean merged) {
            this.sheetName = sheetName; this.startRef = startRef; this.table = table; this.blankCells = blankCells; this.merged = merged;
        }
    }
    static Workbook open(Source source) throws Exception {
        Map<String, byte[]> parts = readParts(source, null);
        byte[] workbook = parts.get("xl/workbook.xml"), rels = parts.get("xl/_rels/workbook.xml.rels");
        if (workbook == null || rels == null) throw new IOException("Not a supported .xlsx workbook (encrypted and .xls files are not supported).");
        RelationshipReader relationships = new RelationshipReader(); parse(rels, relationships);
        WorkbookReader reader = new WorkbookReader(relationships.targets); parse(workbook, reader);
        if (reader.sheets.isEmpty()) throw new IOException("No readable worksheets were found.");
        return new Workbook(reader.sheets, source);
    }
    /** Only metadata, or the chosen sheet plus its shared strings, is held in memory. */
    private static Map<String, byte[]> readParts(Source source, String selected) throws Exception {
        Map<String, byte[]> parts = new HashMap<>();
        int entries = 0; long total = 0;
        InputStream input = source.open();
        if (input == null) throw new IOException("The selected file could not be opened.");
        try (ZipInputStream zip = new ZipInputStream(new LimitedInputStream(input, MAX_COMPRESSED))) {
            ZipEntry entry; byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) throw new IOException("The workbook contains too many files.");
                String name = entry.getName();
                boolean keep = selected == null
                        ? name.equals("xl/workbook.xml") || name.equals("xl/_rels/workbook.xml.rels")
                        : name.equals("xl/sharedStrings.xml") || name.equals(selected);
                ByteArrayOutputStream bytes = keep ? new ByteArrayOutputStream() : null;
                int n;
                while ((n = zip.read(buffer)) != -1) {
                    total += n;
                    if (total > MAX_UNCOMPRESSED) throw new IOException("The expanded workbook exceeds 512 MiB.");
                    if (keep) {
                        if (bytes.size() + n > MAX_PART) throw new IOException("A selected worksheet or shared strings exceeds 32 MiB.");
                        bytes.write(buffer, 0, n);
                    }
                }
                if (keep && parts.put(name, bytes.toByteArray()) != null) throw new IOException("Duplicate workbook entries are not supported.");
                zip.closeEntry();
            }
        }
        return parts;
    }
    private static final class LimitedInputStream extends java.io.FilterInputStream {
        private final long limit; private long count;
        LimitedInputStream(InputStream in, long limit) { super(in); this.limit = limit; }
        private void add(long n) throws IOException { if (n > 0 && (count += n) > limit) throw new IOException("The workbook exceeds the 128 MiB file limit."); }
        @Override public int read() throws IOException { int b = in.read(); if (b >= 0) add(1); return b; }
        @Override public int read(byte[] b, int off, int len) throws IOException { int n = in.read(b, off, len); add(n); return n; }
    }
    private static void parse(byte[] xml, DefaultHandler handler) throws Exception {
        // Only accept ASCII-compatible XML and UTF-16/32. This keeps the DTD scan below
        // effective even on parsers that might otherwise accept uncommon encodings.
        if (!recognizableXml(xml)) throw new IOException("Unsupported workbook XML encoding.");
        // Reject DTDs regardless of whether the device's XML parser supports security flags.
        if (containsAscii(xml, "<!DOCTYPE") || containsAscii(xml, "<!ENTITY"))
            throw new IOException("Workbook XML declarations with entities are not supported.");
        SAXParserFactory factory = SAXParserFactory.newInstance(); factory.setNamespaceAware(true);
        try { factory.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Exception ignored) { }
        try { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false); } catch (Exception ignored) { }
        XMLReader reader = factory.newSAXParser().getXMLReader();
        reader.setEntityResolver((publicId, systemId) -> { throw new SAXException("External entities are not allowed."); });
        reader.setContentHandler(handler); reader.parse(new InputSource(new ByteArrayInputStream(xml)));
    }
    private static boolean recognizableXml(byte[] bytes) {
        int i = 0;
        if (bytes.length >= 4 && ((bytes[0] == 0 && bytes[1] == 0 && (bytes[2] & 0xff) == 0xfe && (bytes[3] & 0xff) == 0xff)
                || ((bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xfe && bytes[2] == 0 && bytes[3] == 0))) i = 4;
        else if (bytes.length >= 3 && (bytes[0] & 0xff) == 0xef && (bytes[1] & 0xff) == 0xbb && (bytes[2] & 0xff) == 0xbf) i = 3;
        else if (bytes.length >= 2 && (((bytes[0] & 0xff) == 0xfe && (bytes[1] & 0xff) == 0xff)
                || ((bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xfe))) i = 2;
        while (i < bytes.length) {
            int b = bytes[i++] & 0xff;
            if (b == 0 || b == ' ' || b == '\n' || b == '\r' || b == '\t') continue;
            return b == '<';
        }
        return false;
    }
    /** Checks ASCII tokens without allocating a second XML-sized string; supports UTF-16/32 zeros. */
    private static boolean containsAscii(byte[] bytes, String token) {
        for (int start = 0; start < bytes.length; start++) {
            if (bytes[start] != '<') continue;
            int at = start, matched = 0;
            while (at < bytes.length && matched < token.length()) {
                int ch = bytes[at++] & 0xff;
                if (ch == 0) continue;
                if (ch >= 'a' && ch <= 'z') ch -= 'a' - 'A';
                if (ch != token.charAt(matched)) break;
                matched++;
            }
            if (matched == token.length()) return true;
        }
        return false;
    }
    private static String attr(Attributes a, String name) {
        String v = a.getValue(name); if (v != null) return v;
        for (int i = 0; i < a.getLength(); i++) if (name.equals(a.getLocalName(i))) return a.getValue(i);
        return null;
    }
    private static String partPath(String target) throws Exception {
        URI reference = new URI(target);
        if (reference.isAbsolute() || reference.getAuthority() != null || reference.getQuery() != null || reference.getFragment() != null)
            throw new IOException("External worksheet paths are not supported.");
        String path = new URI("/xl/workbook.xml").resolve(reference).normalize().getPath();
        if (path == null || !path.startsWith("/xl/") || path.contains("/../")) throw new IOException("Invalid worksheet path.");
        return path.substring(1);
    }
    private static final class RelationshipReader extends DefaultHandler {
        final Map<String, String> targets = new HashMap<>();
        @Override public void startElement(String uri, String local, String q, Attributes a) throws SAXException {
            if (!"Relationship".equals(local)) return;
            String type = attr(a, "Type"), target = attr(a, "Target"), id = attr(a, "Id");
            if (type == null || !type.endsWith("/worksheet") || target == null || id == null) return;
            if ("External".equalsIgnoreCase(attr(a, "TargetMode"))) return;
            try { if (targets.put(id, partPath(target)) != null) throw new SAXException("Duplicate worksheet relation."); }
            catch (SAXException e) { throw e; } catch (Exception e) { throw new SAXException("Invalid worksheet relation."); }
        }
    }
    private static final class WorkbookReader extends DefaultHandler {
        final Map<String, String> targets; final List<Sheet> sheets = new ArrayList<>();
        WorkbookReader(Map<String, String> targets) { this.targets = targets; }
        @Override public void startElement(String uri, String local, String q, Attributes a) throws SAXException {
            if (!"sheet".equals(local)) return;
            String name = attr(a, "name");
            String id = a.getValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
            if (id == null) id = a.getValue("http://purl.oclc.org/ooxml/officeDocument/relationships", "id");
            String path = targets.get(id);
            if (name != null && path != null) {
                if (sheets.size() >= 10000) throw new SAXException("The workbook contains more than 10,000 worksheets.");
                sheets.add(new Sheet(name, path, attr(a, "state")));
            }
        }
    }
    private static List<String> readSharedStrings(byte[] xml) throws Exception {
        List<String> strings = new ArrayList<>(); if (xml == null) return strings;
        parse(xml, new DefaultHandler() {
            StringBuilder text; boolean inText; int phonetic;
            @Override public void startElement(String uri, String local, String q, Attributes a) throws SAXException {
                if ("si".equals(local)) { if (strings.size() >= 200000) throw new SAXException("Too many shared strings."); text = new StringBuilder(); }
                else if ("rPh".equals(local)) phonetic++;
                else if ("t".equals(local) && text != null && phonetic == 0) inText = true;
            }
            @Override public void characters(char[] ch, int start, int length) throws SAXException {
                if (inText && text != null) { if (text.length() + length > 32767) throw new SAXException("A cell is too long."); text.append(ch, start, length); }
            }
            @Override public void endElement(String uri, String local, String q) {
                if ("t".equals(local)) inText = false;
                else if ("rPh".equals(local) && phonetic > 0) phonetic--;
                else if ("si".equals(local)) { strings.add(text.toString()); text = null; }
            }
        });
        return strings;
    }
    private static final class Value {
        final String text; final boolean formula;
        Value(String text, boolean formula) { this.text = text; this.formula = formula; }
    }
    private static final class SheetReader extends DefaultHandler {
        final List<String> strings; final Map<String, Value> cells = new HashMap<>();
        int minRow = Integer.MAX_VALUE, minCol = Integer.MAX_VALUE, maxRow, maxCol;
        long charCount;
        String ref, type, formulaType; StringBuilder value, inline, formula; String current; int phonetic; boolean merged;
        SheetReader(List<String> strings) { this.strings = strings; }
        @Override public void startElement(String uri, String local, String q, Attributes a) throws SAXException {
            if ("mergeCell".equals(local)) merged = true;
            if ("c".equals(local)) {
                ref = attr(a, "r");
                if (ref == null || ref.isEmpty()) throw new SAXException("A cell is missing its reference; this workbook is not supported.");
                type = attr(a, "t"); value = new StringBuilder(); inline = new StringBuilder(); formula = null; formulaType = null;
            } else if (ref != null && "f".equals(local)) {
                formula = new StringBuilder(); formulaType = attr(a, "t"); current = "f";
            } else if (ref != null && "v".equals(local)) current = "v";
            else if (ref != null && "rPh".equals(local)) phonetic++;
            else if (ref != null && "t".equals(local) && phonetic == 0) current = "t";
        }
        @Override public void characters(char[] ch, int start, int length) throws SAXException {
            StringBuilder dest = "f".equals(current) ? formula : "v".equals(current) ? value : "t".equals(current) ? inline : null;
            if (dest != null) { if (dest.length() + length > 32767) throw new SAXException("A cell is too long."); dest.append(ch, start, length); }
        }
        @Override public void endElement(String uri, String local, String q) throws SAXException {
            if ("f".equals(local) || "v".equals(local) || "t".equals(local)) current = null;
            else if ("rPh".equals(local) && phonetic > 0) phonetic--;
            else if ("c".equals(local) && ref != null) {
                try { addCell(); } catch (Exception e) { throw new SAXException(e.getMessage()); }
                ref = null; current = null;
            }
        }
        private void addCell() throws Exception {
            int[] pos = EntryPlan.parseCellRef(ref); int row = pos[0], col = pos[1];
            String text; boolean isFormula = formula != null;
            if (isFormula) {
                if (formulaType != null && !formulaType.equals("normal")) throw new IOException("Shared, array and data-table formulas are not supported; copy them as ordinary formulas or values first.");
                text = "=" + formula;
            } else if ("s".equals(type)) {
                int i = Integer.parseInt(value.toString());
                if (i < 0 || i >= strings.size()) throw new IOException("The workbook has an invalid shared string.");
                text = strings.get(i);
            } else if ("inlineStr".equals(type)) text = inline.toString();
            else if ("b".equals(type)) {
                if (!value.toString().equals("0") && !value.toString().equals("1")) throw new IOException("Invalid Boolean cell.");
                text = value.toString().equals("1") ? "TRUE" : "FALSE";
            } else if ("e".equals(type)) throw new IOException("Error cells are not supported. Fix or replace them in Excel first.");
            else if (type == null || "n".equals(type) || "str".equals(type) || "d".equals(type)) text = value.toString();
            else throw new IOException("Unsupported cell type: " + type);
            if (text.isEmpty()) return; // formatted empty cells are not part of the used bounds
            if (text.length() > EntryPlan.MAX_CELL_CHARS || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0 || text.indexOf('\t') >= 0)
                throw new IOException("A cell contains a line break, tab, or more than 2,000 characters; edit it before importing.");
            String normalized = EntryPlan.cellRef(col, row);
            if (cells.put(normalized, new Value(text, isFormula)) != null) throw new IOException("Duplicate cell coordinates are not supported.");
            charCount += text.length();
            if (charCount > EntryPlan.MAX_TOTAL_CHARS) throw new IOException("The selected worksheet exceeds 2 million characters; split it into smaller plans.");
            minRow = Math.min(minRow, row); maxRow = Math.max(maxRow, row); minCol = Math.min(minCol, col); maxCol = Math.max(maxCol, col);
            if (maxCol - minCol + 1 > TableModel.MAX_UI_COLUMNS || maxRow - minRow > TableModel.MAX_UI_ROWS
                    || (long)(maxCol - minCol + 1) * (maxRow - minRow + 1) > EntryPlan.MAX_CELLS)
                throw new IOException("The used range exceeds the worksheet safety limits (10,001 rows, 256 columns, 50,000 cells). Split it into smaller sheets.");
        }
        Result result(String name) throws IOException {
            if (cells.isEmpty()) throw new IOException("This worksheet has no non-empty cells.");
            TableModel table = new TableModel(); table.removeRow();
            int columns = maxCol - minCol + 1;
            while (table.headings.size() < columns) table.addColumn();
            for (int r = minRow + 1; r <= maxRow; r++) table.addRow();
            int blanks = 0;
            for (int r = minRow; r <= maxRow; r++) for (int c = minCol; c <= maxCol; c++) {
                Value cell = cells.get(EntryPlan.cellRef(c, r));
                if (cell == null) { blanks++; continue; }
                if (r == minRow) {
                    if (cell.formula) throw new IOException("The first used row becomes headings and cannot contain formulas.");
                    table.headings.set(c - minCol, cell.text);
                } else {
                    table.values.get(r - minRow - 1).set(c - minCol, cell.text);
                    table.formulas.get(r - minRow - 1).set(c - minCol, cell.formula);
                }
            }
            return new Result(name, EntryPlan.cellRef(minCol, minRow), table, blanks, merged);
        }
    }
}
