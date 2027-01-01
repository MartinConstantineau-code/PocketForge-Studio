"""Offline network-isolation probe for S0 research workflows.

The probe has two modes:
* baseline: verifies network access exists before isolation;
* offline: verifies public DNS/TCP access is absent while loopback behavior remains explicit.

It does not simulate isolation. Run it inside a real network namespace/container/VM that has no
external route. `tools/offline_network_isolation_test.sh` performs that setup where supported.
"""
import argparse
import socket
import sys


def can_connect(host: str, port: int, timeout: float = 2.0) -> bool:
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except OSError:
        return False


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=["baseline", "offline"])
    args = parser.parse_args()

    external = can_connect("1.1.1.1", 53) or can_connect("8.8.8.8", 53)
    if args.mode == "baseline":
        if not external:
            print("baseline probe failed: external TCP connectivity is unavailable before isolation")
            return 1
        print("baseline probe passed: external TCP connectivity exists before isolation")
        return 0

    if external:
        print("offline probe failed: external TCP connectivity is still available")
        return 1
    print("offline probe passed: external TCP connectivity is unavailable in the isolated environment")
    return 0


if __name__ == "__main__":
    sys.exit(main())
