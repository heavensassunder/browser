package app.excelpilot;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Small generated .xlsx fixtures; no spreadsheets or third-party code are stored in the repo. */
final class XlsxImportTest {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static final String WORKBOOK = "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
            + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>"
            + "<sheet name=\"Expenses\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"Other\" sheetId=\"2\" r:id=\"rId2\"/></sheets></workbook>";
    private static final String RELS = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
            + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"/xl/worksheets/sheet2.xml\"/></Relationships>";
    private static final String NS = "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">";
    private static final String STRINGS = "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
            + "<si><r><t>It</t></r><r><t>em</t></r></si><si><t>Price</t></si><si><t>Tea</t></si></sst>";
    private static byte[] workbook(String sheet, String shared) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            part(zip, "xl/workbook.xml", WORKBOOK); part(zip, "xl/_rels/workbook.xml.rels", RELS);
            if (shared != null) part(zip, "xl/sharedStrings.xml", shared);
            part(zip, "xl/worksheets/sheet1.xml", sheet);
            part(zip, "xl/worksheets/sheet2.xml", NS + "<sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>Other</t></is></c></row></sheetData></worksheet>");
        }
        return output.toByteArray();
    }
    private static void part(ZipOutputStream zip, String name, String xml) throws Exception {
        zip.putNextEntry(new ZipEntry(name)); zip.write(xml.getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
    }
    private static void reject(String sheet) throws Exception {
        try { XlsxImport.open(new ByteArrayInputStream(workbook(sheet, STRINGS))).readSheet(0); }
        catch (Exception expected) { return; }
        throw new AssertionError("unsupported sheet was accepted");
    }
    static void run() throws Exception {
        String sheet = NS + "<sheetData>"
                + "<row r=\"2\"><c r=\"B2\" t=\"s\"><v>0</v></c><c r=\"C2\" t=\"s\"><v>1</v></c></row>"
                + "<row r=\"3\"><c r=\"B3\" t=\"s\"><v>2</v></c><c r=\"C3\"><f>1+2</f><v>3</v></c></row>"
                + "<row r=\"4\"><c r=\"C4\" t=\"b\"><v>1</v></c></row></sheetData><mergeCells><mergeCell ref=\"B5:C5\"/></mergeCells></worksheet>";
        XlsxImport.Workbook workbook = XlsxImport.open(new ByteArrayInputStream(workbook(sheet, STRINGS)));
        check(workbook.sheets.size() == 2 && workbook.sheets.get(1).name.equals("Other"), "worksheet selection");
        XlsxImport.Result result = workbook.readSheet(0);
        check(result.sheetName.equals("Expenses") && result.startRef.equals("B2"), "sheet and start position");
        check(result.table.headings.get(0).equals("Item") && result.table.headings.get(1).equals("Price"), "rich shared headings");
        check(result.table.values.get(0).get(0).equals("Tea"), "shared text");
        check(result.table.values.get(0).get(1).equals("=1+2") && result.table.formulas.get(0).get(1), "formula preserved and marked");
        check(result.table.values.get(1).get(0).isEmpty() && result.table.values.get(1).get(1).equals("TRUE"), "blank positions and boolean preserved");
        check(result.blankCells == 1 && result.merged, "blank and merge warnings");
        try { result.table.build("Expenses", "B2", true); throw new AssertionError("blank cell accepted"); }
        catch (IllegalArgumentException expected) { }
        check(workbook.readSheet(1).table.headings.get(0).equals("Other"), "absolute worksheet relationship");
        reject(NS + "<sheetData><row><c r=\"A1\"><f t=\"shared\" si=\"0\">1+1</f></c></row></sheetData></worksheet>");
        reject(NS + "<sheetData><row><c r=\"A1\" t=\"e\"><v>#REF!</v></c></row></sheetData></worksheet>");
        reject(NS + "<sheetData><row><c r=\"A1\"><f>1+1</f></c></row></sheetData></worksheet>");
        reject(NS + "<sheetData><row><c r=\"A1\" t=\"s\"><v>999</v></c></row></sheetData></worksheet>");
        reject(NS + "<sheetData><row><c r=\"A1\" t=\"inlineStr\"><is><t>A</t></is></c><c r=\"A1\" t=\"inlineStr\"><is><t>B</t></is></c></row></sheetData></worksheet>");
        reject(NS + "<sheetData><row><c t=\"inlineStr\"><is><t>missing ref</t></is></c></row></sheetData></worksheet>");
        reject(NS + "<sheetData><row><c r=\"A1\" t=\"inlineStr\"><is><t>A</t></is></c><c r=\"N1\" t=\"inlineStr\"><is><t>B</t></is></c></row></sheetData></worksheet>");
        reject("<!DOCTYPE worksheet [<!ENTITY xxe SYSTEM 'file:///etc/passwd'>]>" + NS + "<sheetData><row><c r=\"A1\" t=\"inlineStr\"><is><t>&xxe;</t></is></c></row></sheetData></worksheet>");
        check(EntryPlan.parseCellRef("A1048576")[0] == 1048576, "last Excel row supported");
        ByteArrayOutputStream oversized = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(oversized)) {
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] chunk = new byte[8192];
            for (int i = 0; i < 2049; i++) zip.write(chunk); // just over 16 MiB, but compresses well
            zip.closeEntry();
        }
        try { XlsxImport.open(new ByteArrayInputStream(oversized.toByteArray())); throw new AssertionError("zip expansion limit not enforced"); }
        catch (java.io.IOException expected) { check(expected.getMessage().contains("too large"), "clear size error"); }
        try { XlsxImport.open(new ByteArrayInputStream("not a workbook".getBytes(StandardCharsets.UTF_8))); throw new AssertionError("invalid file accepted"); }
        catch (java.io.IOException expected) { }
    }
}
