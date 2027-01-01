#!/usr/bin/env python3
"""Executable S0 disposable containment verification.

This harness uses Linux bubblewrap namespaces plus inherited rlimits. It does not simulate
containment: every verified row is a positive or negative execution result. Exit 77 means the
host cannot support the required namespace mechanism and no containment claim is made.
"""
from __future__ import annotations

import argparse
import json
import os
import shutil
import signal
import subprocess
import sys
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PYTHON = "/usr/bin/python3"
MEMORY_LIMIT_BYTES = 256 * 1024 * 1024
CPU_LIMIT_SECONDS = 1
FILE_LIMIT_BYTES = 1024 * 1024


def run_contained(workspace: Path, code: str, timeout: float = 5.0) -> dict:
    command = [
        "prlimit",
        f"--cpu={CPU_LIMIT_SECONDS}",
        f"--as={MEMORY_LIMIT_BYTES}",
        f"--fsize={FILE_LIMIT_BYTES}",
        "bwrap",
        "--unshare-all",
        "--die-with-parent",
        "--new-session",
        "--proc",
        "/proc",
        "--dev",
        "/dev",
        "--ro-bind",
        "/usr",
        "/usr",
        "--ro-bind",
        "/lib",
        "/lib",
        "--ro-bind",
        "/lib64",
        "/lib64",
        "--bind",
        str(workspace),
        "/workspace",
        "--chdir",
        "/workspace",
        "--setenv",
        "HOME",
        "/workspace",
        "--setenv",
        "PATH",
        "/usr/bin",
        PYTHON,
        "-c",
        code,
    ]
    started = time.monotonic()
    process = subprocess.Popen(
        command,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        start_new_session=True,
    )
    try:
        stdout, stderr = process.communicate(timeout=timeout)
        timed_out = False
    except subprocess.TimeoutExpired:
        os.killpg(process.pid, signal.SIGKILL)
        stdout, stderr = process.communicate()
        timed_out = True
    return {
        "returncode": process.returncode,
        "stdout": stdout[-2000:],
        "stderr": stderr[-2000:],
        "timedOut": timed_out,
        "elapsedMs": int((time.monotonic() - started) * 1000),
    }


def capability(name: str, status: str, evidence: str) -> dict:
    return {"name": name, "status": status, "evidence": evidence}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=ROOT / "build/s0-containment.json")
    args = parser.parse_args()

    results = []
    unsupported = []
    if sys.platform != "linux":
        unsupported.append("Linux namespaces are required")
    if shutil.which("bwrap") is None:
        unsupported.append("bubblewrap (bwrap) is not installed")
    if not Path(PYTHON).exists():
        unsupported.append(f"{PYTHON} is unavailable")
    if unsupported:
        for name in [
            "workspace-write",
            "filesystem-isolation-negative",
            "network-isolation-negative",
            "memory-limit-negative",
            "file-size-limit-negative",
            "cpu-limit-negative",
            "workload-termination",
            "workspace-cleanup",
        ]:
            results.append(capability(name, "skipped", "; ".join(unsupported)))
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps({"schemaVersion": 1, "overall": "skipped", "capabilities": results}, indent=2) + "\n")
        print("S0 containment unsupported; checks skipped loudly: " + "; ".join(unsupported))
        return 77

    workspace = Path(tempfile.mkdtemp(prefix="pocketforge-s0-", dir=ROOT / "research/s0"))
    canary = Path(tempfile.gettempdir()) / f"pocketforge-s0-canary-{os.getpid()}"
    canary.write_text("host-only-canary\n")
    try:
        support = run_contained(workspace, "print(' containment-ok')", timeout=3)
        if support["returncode"] != 0:
            for name in [
                "workspace-write",
                "filesystem-isolation-negative",
                "network-isolation-negative",
                "memory-limit-negative",
                "file-size-limit-negative",
                "cpu-limit-negative",
                "workload-termination",
                "workspace-cleanup",
            ]:
                results.append(capability(name, "skipped", "bubblewrap namespace creation failed: " + support["stderr"].strip()))
            overall = "skipped"
            exit_code = 77
        else:
            allowed = run_contained(workspace, "open('/workspace/allowed.txt','w').write('ok'); print(open('/workspace/allowed.txt').read())")
            results.append(
                capability(
                    "workspace-write",
                    "verified" if allowed["returncode"] == 0 and "ok" in allowed["stdout"] else "failed",
                    f"rc={allowed['returncode']} stdout={allowed['stdout'].strip()!r}",
                )
            )

            fs_code = (
                "import os; "
                f"canary=os.path.exists({str(canary)!r}); "
                "etc=os.path.exists('/etc/passwd'); home=os.path.exists('/home'); "
                "write=False\n"
                "try:\n open('/usr/s0-escape','w').write('x')\nexcept OSError:\n write=True\n"
                "print(f'canary={canary} etc={etc} home={home} writeDenied={write}')"
            )
            fs = run_contained(workspace, fs_code)
            fs_ok = (
                fs["returncode"] == 0
                and "canary=False" in fs["stdout"]
                and "etc=False" in fs["stdout"]
                and "home=False" in fs["stdout"]
                and "writeDenied=True" in fs["stdout"]
            )
            results.append(
                capability(
                    "filesystem-isolation-negative",
                    "verified" if fs_ok else "failed",
                    f"rc={fs['returncode']} stdout={fs['stdout'].strip()!r}",
                )
            )

            net = run_contained(
                workspace,
                "import socket; s=socket.socket(); s.settimeout(.5); print('connectResult=%s' % s.connect_ex(('1.1.1.1',53)))",
            )
            net_ok = net["returncode"] == 0 and "connectResult=0" not in net["stdout"] and "connectResult=" in net["stdout"]
            results.append(
                capability(
                    "network-isolation-negative",
                    "verified" if net_ok else "failed",
                    f"rc={net['returncode']} stdout={net['stdout'].strip()!r}",
                )
            )

            mem = run_contained(workspace, "x=bytearray(512*1024*1024); print('allocated')")
            mem_ok = mem["returncode"] != 0 and "allocated" not in mem["stdout"]
            results.append(
                capability(
                    "memory-limit-negative",
                    "verified" if mem_ok else "failed",
                    f"rc={mem['returncode']} stderr={mem['stderr'].strip().splitlines()[-1:] or ['']}",
                )
            )

            file_limit = run_contained(workspace, "open('/workspace/too-large.bin','wb').write(b'x'*(2*1024*1024)); print('write-complete')")
            file_ok = file_limit["returncode"] != 0 and "write-complete" not in file_limit["stdout"]
            results.append(
                capability(
                    "file-size-limit-negative",
                    "verified" if file_ok else "failed",
                    f"rc={file_limit['returncode']} stdout={file_limit['stdout'].strip()!r} stderr={file_limit['stderr'].strip().splitlines()[-1:] or ['']}",
                )
            )

            cpu = run_contained(workspace, "while True: pass", timeout=5)
            cpu_ok = cpu["returncode"] not in (0, None) and not cpu["timedOut"] and cpu["elapsedMs"] < 4500
            results.append(
                capability(
                    "cpu-limit-negative",
                    "verified" if cpu_ok else "failed",
                    f"rc={cpu['returncode']} elapsedMs={cpu['elapsedMs']} timedOut={cpu['timedOut']}",
                )
            )

            term = run_contained(workspace, "import time; time.sleep(30)", timeout=0.4)
            term_ok = term["timedOut"] and term["elapsedMs"] < 5000
            results.append(
                capability(
                    "workload-termination",
                    "verified" if term_ok else "failed",
                    f"timedOut={term['timedOut']} elapsedMs={term['elapsedMs']} rc={term['returncode']}",
                )
            )
            overall = "verified" if all(item["status"] == "verified" for item in results) else "failed"
            exit_code = 0 if overall == "verified" else 1
    finally:
        canary.unlink(missing_ok=True)
        shutil.rmtree(workspace, ignore_errors=True)

    cleanup_verified = not workspace.exists()
    if results and results[0]["status"] != "skipped":
        results.append(
            capability(
                "workspace-cleanup",
                "verified" if cleanup_verified else "failed",
                f"workspaceExistsAfterCleanup={workspace.exists()}",
            )
        )
        overall = "verified" if all(item["status"] == "verified" for item in results) else "failed"
        exit_code = 0 if overall == "verified" else 1

    payload = {
        "schemaVersion": 1,
        "mechanism": "bubblewrap Linux user/mount/network/pid namespaces plus inherited prlimit CPU/address-space/file-size limits",
        "overall": overall,
        "capabilities": results,
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(payload, indent=2, sort_keys=True) + "\n")
    for item in results:
        print(f"{item['status']}: {item['name']} — {item['evidence']}")
    print(f"S0 containment overall: {overall}")
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
