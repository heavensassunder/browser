"""Visible Windows application for testing a single local Wi-Fi connection."""
import socket
import threading
import tkinter as tk
from tkinter import messagebox
from wifi_test import ConnectionTest


def addresses():
    try:
        found = sorted({a[4][0] for a in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET)
                        if not a[4][0].startswith('127.')})
        return ', '.join(found) or 'Run ipconfig to find your Wi-Fi IPv4 address'
    except OSError:
        return 'Run ipconfig to find your Wi-Fi IPv4 address'


class App:
    def __init__(self):
        self.root = tk.Tk()
        self.root.title('ExcelPilot Wi-Fi — connection test only')
        self.test = None
        self.status = tk.StringVar(value='No test running. This version cannot type into any app.')
        tk.Label(self.root, text='ExcelPilot Wi-Fi connection test', font=('Segoe UI', 16, 'bold')).pack(pady=10)
        tk.Label(self.root, text='Test one tablet connection. No keyboard input will be sent.').pack()
        self.info = tk.Text(self.root, width=80, height=9, wrap='word')
        self.info.pack(padx=15, pady=10)
        tk.Label(self.root, textvariable=self.status, wraplength=550).pack(pady=5)
        tk.Button(self.root, text='Generate one-time connection test', command=self.start).pack(pady=5)
        tk.Button(self.root, text='Stop test', command=self.stop).pack(pady=5)
        self.root.protocol('WM_DELETE_WINDOW', self.quit)

    def start(self):
        if self.test is not None:
            messagebox.showinfo('Test running', 'Stop or finish the current test first.')
            return
        try: test = ConnectionTest()
        except Exception as err:
            messagebox.showerror('Could not start', 'Could not start the local connection test: ' + str(err))
            return
        self.test = test
        self.info.delete('1.0', 'end')
        self.info.insert('1.0', 'PC IPv4 addresses: ' + addresses() + '\nPort: ' + str(test.port)
                         + '\nOne-time code: ' + test.code + '\nCertificate fingerprint (SHA-256):\n' + test.fingerprint
                         + '\n\nEnter these values in ExcelPilot. Keep the code private. Expires after 2 minutes or one attempt.')
        self.status.set('Waiting for one connection. Windows Firewall may ask for private-network access.')
        def worker():
            result = test.run()
            try: self.root.after(0, lambda: self.done(test, result))
            except RuntimeError: pass
        threading.Thread(target=worker, daemon=True).start()

    def done(self, test, result):
        if self.test is test:
            self.test = None
            self.status.set(result)
            self.info.delete('1.0', 'end')

    def stop(self):
        if self.test: self.test.close()
        self.status.set('Stopping test…')

    def quit(self):
        if self.test: self.test.close()
        self.root.destroy()

if __name__ == '__main__':
    App().root.mainloop()
