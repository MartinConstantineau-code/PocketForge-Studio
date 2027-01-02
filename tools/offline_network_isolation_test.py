"""Offline network-isolation probe for S0 research workflows.

The probe has two modes:
* baseline: verifies network access exists before isolation;
* offline: verifies external TCP access is absent and classifies any configured egress as
  predeclared or unexpected according to tools/offline_network_policy.json.

This is a policy-aware connectivity probe, not a full application firewall. It does not simulate
isolation. Run it inside a real network namespace/container/VM that has no external route.
`tools/offline_network_isolation_test.sh` performs that setup where supported.
"""
import argparse
import json
import socket
import sys
from pathlib import Path

POLICY_PATH = Path(__file__).with_name("offline_network_policy.json")
UNEXPECTED_CONTROLS = [("1.1.1.1", 53), ("8.8.8.8", 53)]


def can_connect(host: str, port: int, timeout: float = 2.0) -> bool:
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except OSError:
        return False


def parse_endpoint(value: str) -> tuple[str, int]:
    host, separator, port_text = value.rpartition(":")
    if not separator or not host:
        raise ValueError(f"endpoint must be host:port: {value}")
    port = int(port_text)
    if port < 1 or port > 65535:
        raise ValueError(f"endpoint port out of range: {value}")
    return host, port


def load_policy(path: Path = POLICY_PATH) -> list[tuple[str, int]]:
    data = json.loads(path.read_text())
    if data.get("schemaVersion") != 1:
        raise ValueError("offline network policy schemaVersion must be 1")
    endpoints = data.get("predeclaredEgress")
    if not isinstance(endpoints, list):
        raise ValueError("predeclaredEgress must be a list")
    return [parse_endpoint(str(item)) for item in endpoints]


def classify_results(predeclared: list[tuple[str, int]], connect=can_connect) -> dict:
    predeclared_set = set(predeclared)
    controls = []
    for endpoint in UNEXPECTED_CONTROLS:
        classification = "predeclared" if endpoint in predeclared_set else "unexpected"
        controls.append(
            {
                "endpoint": f"{endpoint[0]}:{endpoint[1]}",
                "classification": classification,
                "reachable": connect(endpoint[0], endpoint[1]),
            }
        )
    for endpoint in sorted(predeclared_set - set(UNEXPECTED_CONTROLS)):
        controls.append(
            {
                "endpoint": f"{endpoint[0]}:{endpoint[1]}",
                "classification": "predeclared",
                "reachable": connect(endpoint[0], endpoint[1]),
            }
        )
    return {"controls": controls}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=["baseline", "offline"])
    parser.add_argument("--policy", type=Path, default=POLICY_PATH)
    args = parser.parse_args()

    try:
        predeclared = load_policy(args.policy)
    except (OSError, ValueError, json.JSONDecodeError) as error:
        print(f"offline network policy invalid: {error}")
        return 1

    results = classify_results(predeclared)
    external = any(item["reachable"] for item in results["controls"])
    if args.mode == "baseline":
        if not external:
            print("baseline probe failed: external TCP connectivity is unavailable before isolation")
            return 1
        print("baseline probe passed: external TCP connectivity exists before isolation")
        return 0

    unexpected_reachable = [
        item["endpoint"] for item in results["controls"]
        if item["classification"] == "unexpected" and item["reachable"]
    ]
    predeclared_reachable = [
        item["endpoint"] for item in results["controls"]
        if item["classification"] == "predeclared" and item["reachable"]
    ]
    if unexpected_reachable:
        print(f"offline probe failed: unexpected external TCP endpoints remain reachable: {unexpected_reachable}")
        return 1
    if predeclared_reachable:
        print(
            "offline probe failed: predeclared external TCP endpoints remain reachable in offline mode "
            f"(must be user-visible and disabled): {predeclared_reachable}"
        )
        return 1
    print(
        "offline probe passed: no unexpected or predeclared external TCP endpoints are reachable; "
        f"policy entries={len(predeclared)}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
