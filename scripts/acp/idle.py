"""Linux and macOS idle bridge comparison. No agent process, account, pairing or IP listener."""
import json
import os
from pathlib import Path
import socket
import statistics
import subprocess
import sys
import tempfile
import time
import uuid


def sample(program):
    with tempfile.TemporaryDirectory(prefix="acp-", dir="/tmp") as state, socket.socket(socket.AF_UNIX) as owner:
        state = str(Path(state).resolve())
        ident = str(uuid.uuid4())
        owner.bind(os.path.join(state, ident + ".sock"))
        owner.listen(1)
        owner.settimeout(6)
        start = time.monotonic_ns()
        cmd = [str(program), "--link-only", "--link-profile", ident, "--link-state", state,
               "--link-bind", "127.0.0.1:43210"]
        proc = subprocess.Popen(cmd, env={"HOME": state, "PATH": os.defpath},
                                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, cwd=state)
        try:
            with owner.accept()[0] as conn:
                conn.settimeout(6)
                with conn.makefile("rb") as stream:
                    status = json.loads(stream.readline(16384))
                if not status.get("ready") or status.get("bound") or status["mode"] != "link-only":
                    raise RuntimeError("unexpected bridge role")
                ready_us = (time.monotonic_ns() - start) // 1000
                time.sleep(0.25)
                if sys.platform == "darwin":
                    rss = int(subprocess.check_output(["ps", "-p", str(proc.pid), "-o", "rss="], timeout=5))
                else:
                    fields = dict(s.split(":", 1) for s in Path(f"/proc/{proc.pid}/status").read_text().splitlines())
                    rss = int(fields["VmRSS"].split()[0])
                conn.sendall(b"stop\n")
                if proc.wait(timeout=5):
                    raise RuntimeError("unclean shutdown")
                return ready_us, rss
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait()


if __name__ == "__main__":
    binaries = [Path(name).resolve(strict=True) for name in sys.argv[1:]]
    observations = {binary: [] for binary in binaries}
    for i in range(5):
        for binary in binaries[::1 if i % 2 == 0 else -1]:
            observations[binary].append(sample(binary))
    for binary, samples in observations.items():
        print(binary.name, binary.stat().st_size, "bytes", samples,
              "median (ready us, RSS KiB)", list(map(statistics.median, zip(*samples))))
