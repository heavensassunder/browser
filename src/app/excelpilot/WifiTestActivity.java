package app.excelpilot;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Temporary, test-only page. This activity cannot send keystrokes or spreadsheet data. */
public final class WifiTestActivity extends Activity {
    private EditText address, port, fingerprint, code;
    private TextView status;
    private Button test;
    private volatile Socket socket;
    private volatile boolean closed;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density); form.setPadding(pad,pad,pad,pad);
        TextView title = new TextView(this); title.setTextSize(24); title.setText("Wi-Fi PC connection test"); form.addView(title);
        TextView help = new TextView(this);
        help.setText("Connection test only: this cannot type or send your worksheet. Run the Windows companion test on the same trusted Wi-Fi. Enter the PC's IPv4 address, port, fingerprint and one-time code exactly as displayed. A new code is required for each test."); form.addView(help);
        address = field(form, "PC Wi-Fi IPv4 address", InputType.TYPE_CLASS_TEXT);
        port = field(form, "Port", InputType.TYPE_CLASS_NUMBER);
        fingerprint = field(form, "SHA-256 fingerprint (64 hex characters)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        code = field(form, "One-time code (32 hex characters)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        code.setSaveEnabled(false); fingerprint.setSaveEnabled(false);
        status = new TextView(this); status.setText("Not connected."); form.addView(status);
        test = new Button(this); test.setText("Test secure connection"); form.addView(test);
        test.setOnClickListener(v -> begin());
        Button back = new Button(this); back.setText("Back to workspace"); back.setOnClickListener(v -> finish()); form.addView(back);
        scroll.addView(form); setContentView(scroll);
    }
    private EditText field(LinearLayout parent, String hint, int inputType) {
        EditText input = new EditText(this); input.setSingleLine(true); input.setHint(hint); input.setInputType(inputType); parent.addView(input); return input;
    }
    private void begin() {
        String host = address.getText().toString().trim(), pin = fingerprint.getText().toString().replace(":", "").replace(" ", "").trim();
        String secret = code.getText().toString().trim(); int number;
        try {
            if (!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) throw new IllegalArgumentException("Enter a numeric IPv4 address.");
            InetAddress ip = InetAddress.getByName(host);
            if (!ip.isSiteLocalAddress() && !ip.isLinkLocalAddress()) throw new IllegalArgumentException("Enter a private local-network IPv4 address.");
            number = Integer.parseInt(port.getText().toString().trim());
            if (number < 1 || number > 65535) throw new IllegalArgumentException("Enter a valid port.");
            if (!pin.matches("(?i)[0-9a-f]{64}") || !secret.matches("(?i)[0-9a-f]{32}")) throw new IllegalArgumentException("Check the fingerprint and one-time code lengths.");
        } catch (Exception invalid) { status.setText(invalid.getMessage() == null ? "Check the connection details." : invalid.getMessage()); return; }
        test.setEnabled(false); status.setText("Connecting securely. No typing will occur.");
        final int selectedPort = number;
        new Thread(() -> {
            String result;
            try {
                byte[] expected = decodeHex(pin);
                X509TrustManager verifier = new X509TrustManager() {
                    public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException { throw new CertificateException("Client certificates are not accepted."); }
                    public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                        try {
                            if (chain == null || chain.length == 0 || !MessageDigest.isEqual(expected, MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded())))
                                throw new CertificateException("Fingerprint mismatch.");
                        } catch (CertificateException e) { throw e; } catch (Exception e) { throw new CertificateException("Could not verify fingerprint."); }
                    }
                    public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                };
                SSLContext context = SSLContext.getInstance("TLS"); context.init(null, new TrustManager[]{verifier}, new SecureRandom());
                Socket raw = new Socket(); socket = raw;
                raw.connect(new InetSocketAddress(host, selectedPort), 10000); raw.setSoTimeout(10000);
                try (SSLSocket tls = (SSLSocket)context.getSocketFactory().createSocket(raw, host, selectedPort, true)) {
                    socket = tls; tls.setEnabledProtocols(new String[]{"TLSv1.2"}); tls.startHandshake();
                    byte[] request = (new JSONObject().put("type", "test").put("code", secret.toUpperCase(java.util.Locale.ROOT)).toString() + "\n").getBytes(StandardCharsets.UTF_8);
                    tls.getOutputStream().write(request); tls.getOutputStream().flush();
                    JSONObject reply = new JSONObject(readLine(tls.getInputStream()));
                    if (!"ok".equals(reply.optString("status")) || !"test-only".equals(reply.optString("mode"))) throw new Exception("Unexpected response.");
                    result = "Secure connection test succeeded. No typing or worksheet data was sent.";
                }
            } catch (Exception failure) { result = "Connection test failed. Check the PC address, port, fingerprint, code, Wi-Fi and Windows Firewall; generate a new test on the PC."; }
            finally { Socket s = socket; socket = null; if (s != null) try { s.close(); } catch (Exception ignored) {} }
            final String text = result;
            runOnUiThread(() -> { if (!closed) { status.setText(text); test.setEnabled(true); code.setText(""); } });
        }, "Wi-Fi connection test").start();
    }
    private static byte[] decodeHex(String value) {
        byte[] bytes = new byte[value.length()/2];
        for (int i=0;i<bytes.length;i++) bytes[i] = (byte)Integer.parseInt(value.substring(i*2,i*2+2),16);
        return bytes;
    }
    private static String readLine(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream(); int b;
        while ((b = input.read()) != -1 && b != '\n') { if (output.size() >= 1024) throw new Exception("Reply too large."); output.write(b); }
        if (b == -1) throw new Exception("Incomplete response.");
        return output.toString("UTF-8");
    }
    @Override protected void onDestroy() {
        closed = true; Socket s = socket; if (s != null) try { s.close(); } catch (Exception ignored) {}
        super.onDestroy();
    }
}
