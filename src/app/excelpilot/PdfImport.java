package app.excelpilot;

import android.app.Activity;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Offline PDF.js in a network-blocked, non-visible WebView. PDF content never becomes code. */
final class PdfImport {
    interface Callback { void success(TableModel table, int pages, int emptyPages, int protectedLines); void failure(String message); }
    private static final int MAX_BYTES = 8 * 1024 * 1024, CHUNK = 40000;
    private final Activity activity;
    private final Callback callback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Integer> pages = new ArrayList<>();
    private final List<String> lines = new ArrayList<>();
    private WebView web;
    private String encoded;
    private boolean ready, started;
    private volatile boolean closed;
    private int pageCount, emptyPages, protectedLines, firstPage, lastPage;
    private long chars;
    private final Runnable timeout = () -> fail("PDF import timed out. Try a smaller file.");
    PdfImport(Activity activity, Callback callback) { this.activity = activity; this.callback = callback; }
    void start(Uri uri, int firstPage, int lastPage) {
        this.firstPage = firstPage; this.lastPage = lastPage;
        main.postDelayed(timeout, 180000);
        try {
            web = new WebView(activity);
            WebSettings settings = web.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setAllowFileAccessFromFileURLs(false);
            settings.setAllowUniversalAccessFromFileURLs(false);
            settings.setBlockNetworkLoads(true);
            web.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, String url) { return true; }
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return true; }
                @Override public void onPageFinished(WebView view, String url) {
                    view.evaluateJavascript("typeof pdfStart === 'function' && !!window.pdfjsLib && !!window.pdfjsWorker", result -> {
                        if (!closed && !"true".equals(result)) fail("The offline PDF reader could not start. Update Android System WebView and try again.");
                    });
                }
                @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                    if (request.isForMainFrame()) fail("Could not start the offline PDF reader on this device.");
                }
            });
            web.addJavascriptInterface(new Bridge(), "PdfBridge");
            web.loadUrl("file:///android_asset/pdf-import/index.html");
        } catch (RuntimeException problem) { fail("Could not start the offline PDF reader on this device."); return; }
        new Thread(() -> {
            try (InputStream input = activity.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new Exception("The selected PDF could not be opened.");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192]; int n;
                while ((n = input.read(buffer)) != -1) {
                    if (closed) return;
                    if (bytes.size() + n > MAX_BYTES) throw new Exception("The PDF exceeds 8 MiB. Split it into smaller PDFs.");
                    bytes.write(buffer, 0, n);
                }
                String data = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
                main.post(() -> { if (!closed) { encoded = data; beginIfReady(); } });
            } catch (Exception error) { main.post(() -> fail(error.getMessage() == null ? "Could not read this PDF." : error.getMessage())); }
        }, "Read PDF").start();
    }
    private void beginIfReady() {
        if (!closed && !started && ready && encoded != null) { started = true; sendChunk(0); }
    }
    private void sendChunk(int offset) {
        if (closed || web == null) return;
        if (offset >= encoded.length()) { encoded = null; web.evaluateJavascript("pdfStart(" + firstPage + "," + lastPage + ")", null); return; }
        int end = Math.min(encoded.length(), offset + CHUNK);
        // Base64 consists only of characters safe in a quoted JavaScript literal.
        web.evaluateJavascript("pdfAppend('" + encoded.substring(offset, end) + "')", ignored -> sendChunk(end));
    }
    void cancel() {
        if (closed) return;
        closed = true; encoded = null; main.removeCallbacks(timeout);
        if (web != null) { web.stopLoading(); web.removeJavascriptInterface("PdfBridge"); web.destroy(); web = null; }
        synchronized (lines) { lines.clear(); pages.clear(); }
    }
    private void fail(String message) { if (!closed) { cancel(); callback.failure(message); } }
    private final class Bridge {
        @JavascriptInterface public void ready() { main.post(() -> { if (!closed) { ready = true; beginIfReady(); } }); }
        @JavascriptInterface public void begin(int count) { synchronized (lines) { if (!closed) pageCount = count; } }
        @JavascriptInterface public void line(int page, String text) {
            synchronized (lines) {
                if (closed) return;
                if (page < 1 || page > 100 || text == null || text.length() > 1800 || lines.size() >= 8000 || chars + text.length() > 1500000) {
                    main.post(() -> fail("PDF extraction exceeded a safety limit. Split the PDF into smaller files.")); return;
                }
                // Prevent spreadsheet formula interpretation of untrusted PDF text.
                if (!text.isEmpty() && "=+-@".indexOf(text.charAt(0)) >= 0) { text = "Text: " + text; protectedLines++; }
                lines.add(text); pages.add(page); chars += text.length();
            }
        }
        @JavascriptInterface public void pageDone(int page, int count) { synchronized (lines) { if (!closed && count == 0) emptyPages++; } }
        @JavascriptInterface public void error(String message) { main.post(() -> fail(message)); }
        @JavascriptInterface public void complete() {
            main.post(() -> {
                if (closed) return;
                TableModel table = new TableModel(); table.addColumn(); table.addColumn(); table.removeRow();
                table.headings.set(0, "PDF page"); table.headings.set(1, "Line"); table.headings.set(2, "Extracted text");
                int count, empty, protectedCount;
                synchronized (lines) {
                    if (lines.isEmpty()) { fail("No selectable text was found. Scanned or image-only PDFs need OCR, which this importer does not provide."); return; }
                    int previousPage = -1, lineNo = 0;
                    for (int i = 0; i < lines.size(); i++) {
                        int page = pages.get(i); if (page != previousPage) { previousPage = page; lineNo = 0; }
                        table.addRow(); int row = table.values.size() - 1;
                        table.values.get(row).set(0, Integer.toString(page));
                        table.values.get(row).set(1, Integer.toString(++lineNo));
                        table.values.get(row).set(2, lines.get(i));
                    }
                    count = pageCount; empty = emptyPages; protectedCount = protectedLines;
                }
                cancel(); callback.success(table, count, empty, protectedCount);
            });
        }
    }
}
