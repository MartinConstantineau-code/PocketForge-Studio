#!/usr/bin/env python3
"""Executable S0 disposable containment verification.

This harness uses Linux bubblewrap namespaces plus inherited rlimits. It does not simulate
containment: every verified row is a positive or negative execution result. Exit 77 means the
host cannot support the required namespace mechanism and no containment claim is made.

Scope is deliberately narrow: only the fixed, reviewed synthetic workloads below are executed.
Arbitrary, user-generated, model-generated or subprocess-spawning workloads are outside the
proved S0 scope and must be refused until process-tree containment is separately proved.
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
import threading
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PYTHON = "/usr/bin/python3"
MEMORY_LIMIT_BYTES = 256 * 1024 * 1024
CPU_LIMIT_SECONDS = 1
FILE_LIMIT_BYTES = 1024 * 1024
OUTPUT_LIMIT_BYTES = 64 * 1024
WORKSPACE_AUDIT_LIMIT_BYTES = 2 * 1024 * 1024
SECRET_CANARY_NAME = "PFO_S0_SECRET_CANARY"
SECRET_CANARY_VALUE = "synthetic-host-only-secret"


def capability(name: str, status: str, evidence: str) -> dict:
    return {"name": name, "status": status, "evidence": evidence}


def sandbox_environment() -> dict[str, str]:
    # Deliberately do not copy os.environ. CI credentials, cloud tokens and arbitrary host
    # variables are stripped before the sandbox process is launched.
    return {
        "HOME": "/workspace",
        "PATH": "/usr/bin",
        "LANG": "C.UTF-8",
        "LC_ALL": "C.UTF-8",
    }


def read_bounded(pipe, state: dict, key: str, limit: int, on_overflow=None) -> None:
    tail = bytearray()
    while True:
        chunk = pipe.read(4096)
        if not chunk:
            break
        state[key + "TotalBytes"] += len(chunk)
        if state[key + "TotalBytes"] > limit:
            if not state[key + "Overflow"]:
                state[key + "Overflow"] = True
                if on_overflow is not None:
                    on_overflow()
            continue
        tail.extend(chunk)
        if len(tail) > limit:
            del tail[: len(tail) - limit]
    state[key] = bytes(tail).decode("utf-8", errors="replace")


def workspace_size(path: Path) -> int:
    total = 0
    if not path.exists():
        return 0
    for item in path.rglob("*"):
        try:
            if item.is_file():
                total += item.stat().st_size
        except OSError:
            pass
    return total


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
        "--clearenv",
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
        "--setenv",
        "LANG",
        "C.UTF-8",
        PYTHON,
        "-c",
        code,
    ]
    started = time.monotonic()
    process = subprocess.Popen(
        command,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        start_new_session=True,
        env=sandbox_environment(),
    )
    state = {
        "stdout": "",
        "stderr": "",
        "stdoutTotalBytes": 0,
        "stderrTotalBytes": 0,
        "stdoutOverflow": False,
        "stderrOverflow": False,
    }
    output_termination_lock = threading.Lock()
    output_termination_requested = False

    def terminate_output_overrun() -> None:
        nonlocal output_termination_requested
        with output_termination_lock:
            if output_termination_requested:
                return
            output_termination_requested = True
            state["outputTerminated"] = True
        try:
            os.killpg(process.pid, signal.SIGKILL)
        except (ProcessLookupError, PermissionError):
            pass

    readers = [
        threading.Thread(target=read_bounded, args=(process.stdout, state, "stdout", OUTPUT_LIMIT_BYTES, terminate_output_overrun), daemon=True),
        threading.Thread(target=read_bounded, args=(process.stderr, state, "stderr", OUTPUT_LIMIT_BYTES, terminate_output_overrun), daemon=True),
    ]
    for reader in readers:
        reader.start()
    timed_out = False
    try:
        process.wait(timeout=timeout)
    except subprocess.TimeoutExpired:
        timed_out = True
        try:
            os.killpg(process.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        process.wait()
    for reader in readers:
        reader.join(timeout=1)
    return {
        "returncode": process.returncode,
        "stdout": state["stdout"][-2000:],
        "stderr": state["stderr"][-2000:],
        "stdoutTotalBytes": state["stdoutTotalBytes"],
        "stderrTotalBytes": state["stderrTotalBytes"],
        "outputOverflow": state["stdoutOverflow"] or state["stderrOverflow"],
        "outputTerminated": bool(state.get("outputTerminated")),
        "timedOut": timed_out,
        "elapsedMs": int((time.monotonic() - started) * 1000),
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=ROOT / "build/s0-containment.json")
    args = parser.parse_args()

    names = [
        "environment-isolation-negative",
        "output-capture-limit-negative",
        "workspace-write",
        "filesystem-isolation-negative",
        "network-isolation-negative",
        "memory-limit-negative",
        "file-size-limit-negative",
        "cpu-limit-negative",
        "workload-termination",
        "workspace-usage-bounded",
        "workspace-cleanup",
    ]
    results = []
    unsupported = []
    if sys.platform != "linux":
        unsupported.append("Linux namespaces are required")
    if shutil.which("bwrap") is None:
        unsupported.append("bubblewrap (bwrap) is not installed")
    if not Path(PYTHON).exists():
        unsupported.append(f"{PYTHON} is unavailable")
    if unsupported:
        for name in names:
            results.append(capability(name, "skipped", "; ".join(unsupported)))
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps({"schemaVersion": 2, "overall": "skipped", "capabilities": results}, indent=2) + "\n")
        print("S0 containment unsupported; checks skipped loudly: " + "; ".join(unsupported))
        return 77

    workspace = Path(tempfile.mkdtemp(prefix="pocketforge-s0-", dir=ROOT / "research/s0"))
    canary = Path(tempfile.gettempdir()) / f"pocketforge-s0-canary-{os.getpid()}"
    canary.write_text("host-only-canary\n")
    overall = "failed"
    exit_code = 1
    try:
        support = run_contained(workspace, "print('containment-ok')", timeout=3)
        if support["returncode"] != 0:
            for name in names:
                results.append(capability(name, "skipped", "bubblewrap namespace creation failed: " + support["stderr"].strip()))
            overall = "skipped"
            exit_code = 77
        else:
            os.environ[SECRET_CANARY_NAME] = SECRET_CANARY_VALUE
            env_code = (
                "import os; "
                f"print('canaryPresent=%s home=%s path=%s github=%s cloud=%s' % ({SECRET_CANARY_NAME!r} in os.environ, os.environ.get('HOME'), os.environ.get('PATH'), any(k.startswith('GITHUB_') for k in os.environ), any(k.startswith(('AWS_','AZURE_','GOOGLE_','GCLOUD_') ) for k in os.environ)))"
            )
            env_probe = run_contained(workspace, env_code)
            env_ok = (
                env_probe["returncode"] == 0
                and "canaryPresent=False" in env_probe["stdout"]
                and "home=/workspace" in env_probe["stdout"]
                and "path=/usr/bin" in env_probe["stdout"]
                and "github=False" in env_probe["stdout"]
                and "cloud=False" in env_probe["stdout"]
            )
            results.append(
                capability(
                    "environment-isolation-negative",
                    "verified" if env_ok else "failed",
                    f"rc={env_probe['returncode']} stdout={env_probe['stdout'].strip()!r}",
                )
            )

            output_probe = run_contained(
                workspace,
                "import sys\nwhile True:\n sys.stdout.write('x'*4096); sys.stdout.flush()",
                timeout=3,
            )
            output_ok = (
                output_probe["outputOverflow"]
                and output_probe["outputTerminated"]
                and output_probe["stdoutTotalBytes"] > OUTPUT_LIMIT_BYTES
                and output_probe["returncode"] != 0
                and len(output_probe["stdout"].encode()) <= 2000
            )
            results.append(
                capability(
                    "output-capture-limit-negative",
                    "verified" if output_ok else "failed",
                    f"capturedBytes={len(output_probe['stdout'].encode())} totalBytes={output_probe['stdoutTotalBytes']} overflow={output_probe['outputOverflow']} terminated={output_probe['outputTerminated']} rc={output_probe['returncode']} limit={OUTPUT_LIMIT_BYTES}",
                )
            )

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

            used = workspace_size(workspace)
            results.append(
                capability(
                    "workspace-usage-bounded",
                    "verified" if used <= WORKSPACE_AUDIT_LIMIT_BYTES else "failed",
                    f"workspaceBytes={used} auditLimit={WORKSPACE_AUDIT_LIMIT_BYTES}; fixed reviewed workloads only, arbitrary/subprocess workloads refused by scope",
                )
            )
            overall = "verified" if all(item["status"] == "verified" for item in results) else "failed"
            exit_code = 0 if overall == "verified" else 1
    finally:
        os.environ.pop(SECRET_CANARY_NAME, None)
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
        "schemaVersion": 2,
        "mechanism": "bubblewrap Linux user/mount/network/pid namespaces, cleared allowlisted environment, bounded output capture, inherited prlimit CPU/address-space/file-size limits, workspace-use audit",
        "scope": "fixed reviewed synthetic workloads only; arbitrary/model-generated/subprocess-spawning workloads are refused until process-tree containment is proved",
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
