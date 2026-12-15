"""Run chat-recovery on a debug phone against an ephemeral loopback TLS server.

Requires the debug and instrumentation APKs, adb, Python 3 and OpenSSL.
Set ANDROID_SERIAL when several phones are attached. No public IRC traffic.
"""
import base64
import concurrent.futures
import json
from pathlib import Path
import socket
import ssl
import subprocess
import tempfile
import time
import uuid

PACKAGE = "net.vash.ft8cbdroid"
NICK = "CB_989XZ981"
CHANNEL = "#xzgroup"


def adb(*args, timeout=15):
    return subprocess.check_output(["adb", *args], timeout=timeout, text=True).strip()


def certificates(folder):
    def openssl(*args):
        subprocess.run(["openssl", *args], cwd=folder, check=True, capture_output=True, timeout=15)

    def issue(name, dns, issuer):
        extension = folder / (name + ".ext")
        extension.write_text(f"subjectAltName=DNS:{dns}\nextendedKeyUsage=serverAuth\nbasicConstraints=CA:FALSE\n")
        openssl("req", "-new", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=" + dns,
                "-keyout", name + ".key", "-out", name + ".csr")
        openssl("x509", "-req", "-in", name + ".csr", "-CA", issuer + ".crt", "-CAkey", issuer + ".key",
                "-CAcreateserial", "-out", name + ".crt", "-days", "1", "-extfile", extension.name)
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(folder / (name + ".crt"), folder / (name + ".key"))
        return context

    for issuer in ("fixture", "unknown"):
        openssl("req", "-new", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                "-subj", "/CN=" + issuer, "-addext", "basicConstraints=critical,CA:TRUE",
                "-addext", "keyUsage=critical,keyCertSign,cRLSign",
                "-keyout", issuer + ".key", "-out", issuer + ".crt")
    ca = ssl.PEM_cert_to_DER_cert((folder / "fixture.crt").read_text())
    return (base64.urlsafe_b64encode(ca).decode(), issue("valid", "irc.azzurra.chat", "fixture"),
            issue("wrong", "wrong.invalid", "fixture"), issue("other", "irc.azzurra.chat", "unknown"))


def moderation_peer(port, trust):
    """The second client uses the same temporary CA and never resolves a public hostname."""
    with socket.create_connection(("127.0.0.1", port), timeout=45) as raw:
        with trust.wrap_socket(raw, server_hostname="irc.azzurra.chat") as tls, tls.makefile("rb") as stream:
            tls.sendall(f"NICK {NICK}\r\n".encode())
            if not stream.readline().startswith(b":fixture 433 "):
                raise AssertionError("Expected nickname collision")
            tls.sendall(b"NICK CB_26AT101\r\nUSER peer 0 * :Local peer\r\n")
            if not stream.readline().startswith(b":fixture 001 "):
                raise AssertionError("Missing peer welcome")
            tls.sendall(b"JOIN #xzgroup\r\n")
            if not stream.readline().startswith(b":CB_26AT101!test@local JOIN "):
                raise AssertionError("Peer did not join")
            tls.sendall(b"PRIVMSG #xzgroup :Sample &cc=ignored\r\n")
            if not stream.readline().endswith(b" :Start flood\r\n"):
                raise AssertionError("No flood request")
            tls.sendall(b"PRIVMSG #xzgroup :Hidden\r\n" * 250)


def moderation_exchange(listener, valid, trust, send, expect):
    with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
        peer = pool.submit(moderation_peer, listener.getsockname()[1], trust)
        raw, _ = listener.accept()
        raw.settimeout(45)
        with raw, valid.wrap_socket(raw, server_side=True) as tls, tls.makefile("rb") as stream:
            def read(expected):
                if stream.readline(513) != (expected + "\r\n").encode():
                    raise AssertionError("Unexpected peer frame")

            read("NICK " + NICK)
            tls.sendall(f":fixture 433 * {NICK} :Nickname in use\r\n".encode())
            read("NICK CB_26AT101")
            read("USER peer 0 * :Local peer")
            tls.sendall(b":fixture 001 CB_26AT101 :Welcome\r\n")
            read("JOIN #xzgroup")
            tls.sendall(b":CB_26AT101!test@local JOIN :#xzgroup\r\n")
            read("PRIVMSG #xzgroup :Sample &cc=ignored")
            send(":CB_26AT101!test@local PRIVMSG #xzgroup :Sample &cc=ignored")
            expect("PRIVMSG #xzgroup :Start flood")
            tls.sendall(f":{NICK}!test@local PRIVMSG #xzgroup :Start flood\r\n".encode())
            for _ in range(250):
                read("PRIVMSG #xzgroup :Hidden")
                send(":cb_26at101!test@local PRIVMSG #xzgroup :Hidden")
        peer.result(timeout=5)
    send("PING :after-flood")
    expect("PONG :after-flood")
    time.sleep(0.5)
    send(":fixture!test@local PRIVMSG #xzgroup :After flood")


def serve(listener, trust, valid, wrong, other):
    for step, context in enumerate((valid, valid, wrong, other, valid)):
        raw, _ = listener.accept()
        with raw:
            raw.settimeout(45)
            try:
                tls = context.wrap_socket(raw, server_side=True)
            except (ssl.SSLError, ConnectionResetError):
                if step not in (2, 3):
                    raise
                continue
            with tls, tls.makefile("rb") as stream:
                if step in (2, 3):
                    # Some providers complete TLS before the endpoint check. No IRC data may follow.
                    if stream.read(1):
                        raise AssertionError("Identity sent to an invalid server")
                    continue

                def expect(line):
                    if stream.readline(513) != (line + "\r\n").encode():
                        raise AssertionError(f"Unexpected IRC frame at stage {step}, expected {line.split()[0]}")

                def send(*lines):
                    tls.sendall("".join(line + "\r\n" for line in lines).encode())

                expect("NICK " + NICK)
                expect("USER eightcb 0 * :8CBdroid")
                send("PING :registration")
                expect("PONG :registration")
                if step == 4:
                    continue
                send(f":fixture 001 {NICK} :Welcome")
                expect("JOIN " + CHANNEL)
                send(f":{NICK}!test@local JOIN :{CHANNEL}", f":somebody!u@host PRIVMSG {NICK} :private",
                     ":somebody!u@host PRIVMSG #other :elsewhere", f":somebody!u@host INVITE {NICK} :#other",
                     f":somebody!u@host PRIVMSG {CHANNEL} :\x01VERSION\x01",
                     f":somebody!u@host PRIVMSG {CHANNEL} :" + ("First session" if step == 0 else "After reconnect"))
                if step == 0:
                    expect(f"PRIVMSG {CHANNEL} :Send once")
                else:
                    expect(f"PRIVMSG {CHANNEL} :Start peer")
                    moderation_exchange(listener, valid, trust, send, expect)
                    expect(f"PRIVMSG {CHANNEL} :End fixture")
                    send(f":moderator!u@host KICK {CHANNEL} {NICK} :Test removal")
                    if stream.read(1):
                        raise AssertionError("Unexpected data after kick")
    listener.settimeout(2.4)
    try:
        extra, _ = listener.accept()
    except socket.timeout:
        return
    extra.close()
    raise AssertionError("Unexpected connection after Disconnect")


def main():
    run = uuid.uuid4().hex
    with tempfile.TemporaryDirectory() as folder, socket.socket() as listener:
        ca, *contexts = certificates(Path(folder))
        listener.bind(("127.0.0.1", 0))
        listener.listen(3)
        listener.settimeout(45)
        port = int(adb("reverse", "tcp:0", f"tcp:{listener.getsockname()[1]}"))
        try:
            with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
                trust = ssl.create_default_context(cafile=str(Path(folder) / "fixture.crt"))
                server = pool.submit(serve, listener, trust, *contexts)
                adb("shell", "am", "force-stop", "--user", "0", PACKAGE)
                adb("shell", "am", "instrument", "-w", "-e", "scenario", "chat-recovery",
                    "-e", "preview_run", run, "-e", "chat_fixture", f"{port}:{ca}",
                    PACKAGE + ".test/" + PACKAGE + ".validation.WaveformPhoneChecks", timeout=110)
                report = json.loads(adb("shell", "run-as", PACKAGE, "cat", "cache/chat-recovery-report.json"))
                print(json.dumps(report, indent=2), flush=True)
                if report["run"] != run or report["result"] != "PASS":
                    raise RuntimeError("Device check failed")
                server.result(timeout=10)
        finally:
            adb("reverse", "--remove", f"tcp:{port}")


if __name__ == "__main__":
    main()
