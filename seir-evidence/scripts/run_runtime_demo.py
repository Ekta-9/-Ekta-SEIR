"""Runtime-evidence experiment, end to end (Data & Evolution report §7.4).

Starts spring-petclinic with the OpenTelemetry Java agent, drives a fixed workload over HTTP,
stops the app, then turns the captured traces into RUNTIME evidence and scores it against
experiments/runtime/petclinic_expected.yaml.

One-time setup (from seir-evidence/):
    curl -L -o workspace/tools/opentelemetry-javaagent.jar \
      https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/latest/download/opentelemetry-javaagent.jar
    cd workspace/repos/spring-projects__spring-petclinic && ./mvnw -DskipTests package   # Java 17+

Run:
    python -m scripts.run_runtime_demo
"""

import argparse
import os
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

import yaml

from app.config import load_settings

PORT = 8080
STARTUP_TIMEOUT_SECONDS = 180
# On Windows, terminate() is a hard kill: the agent's shutdown flush never runs. So export
# every 0.5 s and wait well past that before stopping, or the last spans are lost.
FLUSH_SECONDS = 15

# (method, path, form data) — matches `workload` in experiments/runtime/petclinic_expected.yaml
WORKLOAD = [
    ("GET", "/", None),
    ("GET", "/owners/find", None),
    ("GET", "/owners?lastName=", None),
    ("GET", "/owners?lastName=Davis", None),
    ("GET", "/owners/1", None),
    ("GET", "/owners/1/edit", None),
    ("GET", "/owners/new", None),
    ("POST", "/owners/new", {"firstName": "Ada", "lastName": "Lovelace", "address": "1 Analytical St",
                             "city": "London", "telephone": "0123456789"}),
    ("GET", "/owners/1/pets/new", None),
    ("GET", "/owners/1/pets/1/visits/new", None),
    ("POST", "/owners/1/pets/1/visits/new", {"date": "2026-12-01", "description": "annual check-up"}),
    ("GET", "/vets.html", None),
    ("GET", "/vets", None),
]


def agent_args(agent: Path) -> list[str]:
    return [
        f"-javaagent:{agent}",
        "-Dotel.service.name=spring-petclinic",
        "-Dotel.traces.exporter=logging-otlp",        # OTLP JSON to stdout, one line per batch
        "-Dotel.metrics.exporter=none",
        "-Dotel.logs.exporter=none",
        "-Dotel.bsp.schedule.delay=500",
        # Controller spans (OwnerController.showOwner) are off by default in agent 2.x;
        # without them every controller would wrongly look "not observed".
        "-Dotel.instrumentation.common.experimental.controller-telemetry.enabled=true",
    ]


def port_in_use(port: int) -> bool:
    with socket.socket() as probe:
        return probe.connect_ex(("127.0.0.1", port)) == 0


def stop(process: subprocess.Popen) -> None:
    """Stop the app AND its children. On Windows `java` is often a launcher (Oracle javapath)
    that starts the real JVM as a child; terminate() would kill only the launcher and leave
    petclinic running on the port, silently serving the next experiment."""
    if os.name == "nt":
        subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"], capture_output=True)
    else:
        process.terminate()
    try:
        process.wait(timeout=30)
    except subprocess.TimeoutExpired:
        process.kill()


def wait_until_up(base: str, process: subprocess.Popen) -> None:
    deadline = time.time() + STARTUP_TIMEOUT_SECONDS
    while time.time() < deadline:
        if process.poll() is not None:
            sys.exit("petclinic exited during startup; see the trace log for the error")
        try:
            urllib.request.urlopen(base + "/", timeout=2)
            return
        except (urllib.error.URLError, ConnectionError, TimeoutError):
            time.sleep(2)
    sys.exit(f"petclinic did not start within {STARTUP_TIMEOUT_SECONDS}s")


def drive(base: str) -> None:
    for method, path, form in WORKLOAD:
        data = urllib.parse.urlencode(form).encode() if form else None
        request = urllib.request.Request(base + path, data=data, method=method)
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                status = response.status
        except urllib.error.HTTPError as exc:
            status = exc.code
        print(f"  {method:<4} {path:<36} {status}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--snapshot-dir", type=Path,
                        default=Path("data/spring-projects__spring-petclinic/818c4136ea97"))
    parser.add_argument("--expected", type=Path, default=Path("experiments/runtime/petclinic_expected.yaml"))
    args = parser.parse_args()

    settings = load_settings()
    repo = settings.repos_dir / "spring-projects__spring-petclinic"
    agent = settings.workspace_dir / "tools" / "opentelemetry-javaagent.jar"
    jars = sorted((repo / "target").glob("spring-petclinic-*.jar"))
    if not agent.exists() or not jars:
        sys.exit("missing agent jar or petclinic build; see the one-time setup in this script's docstring")

    if port_in_use(PORT):
        sys.exit(f"port {PORT} is already in use: stop that process first, or the workload would hit "
                 f"another app and the traces would be wrong")
    trace_log = args.snapshot_dir / "runtime_traces.log"
    base = f"http://localhost:{PORT}"
    print(f"starting petclinic with the OpenTelemetry agent -> {trace_log}")
    with trace_log.open("w", encoding="utf-8") as log:
        process = subprocess.Popen(["java", *agent_args(agent), "-jar", str(jars[-1]), f"--server.port={PORT}"],
                                   stdout=log, stderr=subprocess.STDOUT, cwd=repo)
        try:
            wait_until_up(base, process)
            print("workload:")
            drive(base)
            time.sleep(FLUSH_SECONDS)
        finally:
            stop(process)
    if port_in_use(PORT):
        sys.exit(f"petclinic is still listening on port {PORT} after stop; kill it before re-running")

    workload = yaml.safe_load(args.expected.read_text(encoding="utf-8"))["workload"]
    subprocess.run([sys.executable, "-m", "scripts.collect_runtime", str(args.snapshot_dir), str(trace_log),
                    "--coverage", "PARTIAL", "--workload", workload, "--expected", str(args.expected)],
                   check=True)


if __name__ == "__main__":
    main()
