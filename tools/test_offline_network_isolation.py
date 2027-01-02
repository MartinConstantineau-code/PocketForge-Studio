#!/usr/bin/env python3
"""Unit controls for offline egress classification without depending on host network access."""
import importlib.util
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("offline_network_isolation_test.py")
spec = importlib.util.spec_from_file_location("offline_probe", MODULE_PATH)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


def fake_connect(reachable):
    def connect(host, port, timeout=2.0):
        return (host, port) in reachable
    return connect


def main():
    assert module.parse_endpoint("example.invalid:443") == ("example.invalid", 443)

    none = module.classify_results([], connect=fake_connect(set()))
    assert all(not item["reachable"] for item in none["controls"])
    assert {item["classification"] for item in none["controls"]} == {"unexpected"}

    unexpected = module.classify_results([], connect=fake_connect({("1.1.1.1", 53)}))
    assert any(item["classification"] == "unexpected" and item["reachable"] for item in unexpected["controls"])

    predeclared = module.classify_results(
        [("1.1.1.1", 53), ("example.invalid", 443)],
        connect=fake_connect({("1.1.1.1", 53), ("example.invalid", 443)}),
    )
    by_endpoint = {item["endpoint"]: item for item in predeclared["controls"]}
    assert by_endpoint["1.1.1.1:53"]["classification"] == "predeclared"
    assert by_endpoint["example.invalid:443"]["classification"] == "predeclared"
    assert by_endpoint["8.8.8.8:53"]["classification"] == "unexpected"
    print("offline network classification controls passed")


if __name__ == "__main__":
    main()
