# ExcelPilot Windows companion — connection test preview

This is a **connection test only**. It cannot type, send keys, open Excel, read a
workbook or receive spreadsheet contents. Bluetooth remains the typing route.

## Windows setup

Install Python 3 with Tkinter from python.org. In PowerShell, from this folder:

```powershell
py -3 -m pip install -r requirements.txt
py -3 app.py
```

Press **Generate one-time connection test**. On the Android tablet, open
ExcelPilot → **Connections, diagnostics & history** → **Wi-Fi PC connection
test (preview)**. Enter the PC's Wi-Fi IPv4 address, port, fingerprint and
one-time code shown in the Windows window. Compare the fingerprint carefully;
it authenticates the PC before the code is sent. If multiple IPv4 addresses are
shown, choose the Wi-Fi adapter's address (Windows `ipconfig` can help). Allow
Python through Windows Firewall on **private networks only** if prompted.

The PC accepts one connection attempt or waits for two minutes, then destroys
the one-use code and temporary certificate. Generate another test if it fails.
Both devices need to reach each other: guest-network isolation, VPNs and firewall
rules can prevent it. Connection is TLS 1.2+ with a manually verified SHA-256
certificate fingerprint and a random 128-bit one-time code. Pairing values are
not saved by the tablet. Use a trusted local network and keep the code private.
The PC test accepts only private/local IPv4 clients. It does not yet provide
persistent pairing or any guarantee about where Windows will send input.

## Status

The final typing companion, authorization, emergency stop, navigation verification,
reviewed-plan handoff and recovery are **not implemented**. The connection test
proves connectivity only; it does not prove Excel or Mouse Without Borders can
receive input. Do not use this preview as a typing solution.

Developer tests (no Windows input or external network required):

```powershell
py -3 -m unittest discover -s tests -v
```
