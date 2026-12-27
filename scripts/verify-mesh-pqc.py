#!/usr/bin/env python3
"""Validate the OBS Istio overlay or inspect one sidecar-to-sidecar route.

Use istioctl 1.32.2 (or set ISTIOCTL to its path). Offline mode needs PyYAML 6.

  python3 scripts/verify-mesh-pqc.py
  python3 scripts/verify-mesh-pqc.py namespace --context staging --namespace obs
  python3 scripts/verify-mesh-pqc.py live --context staging --namespace obs \
    --source-pod corporate-abc --destination-pod auth-xyz --service obs-auth-service --port 9090
  python3 scripts/verify-mesh-pqc.py dumps --namespace obs --service obs-auth-service --port 9090 \
    --source-dump source.json --destination-dump destination.json

Use --target-port if the destination workload port differs from the Service port.
The dumps are Envoy /config_dump files. Live mode reads proxy configuration only.
Namespace mode uses kubectl to enumerate the active pods in a dedicated OBS namespace,
including native sidecars, and checks their effective mesh listeners and internal clusters.
Optional --stats on a live route also checks cumulative upstream counters after sending test traffic.
It needs Envoy stats for ssl.curves and ssl.versions enabled on the source proxy.
These checks cover the specified xDS objects. They cannot prove traffic interception,
the actual endpoint selected by load balancing or the security of application TLS.
"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile


GROUP = "X25519MLKEM768"
MANIFESTS = Path(__file__).resolve().parents[1] / "deploy" / "istio"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def istioctl(*args):
    # Never persist proxy dumps, credentials or admin responses.
    return subprocess.run([os.environ.get("ISTIOCTL", "istioctl"), *args], check=True,
                          stdout=subprocess.PIPE, text=True, timeout=60).stdout


def offline():
    try:
        import yaml
    except ImportError:
        raise ValueError("Install PyYAML 6 in a Python virtual environment to check the rendered manifest")
    rules = MANIFESTS / "obs-mtls.yaml"
    istioctl("validate", "-f", rules)
    istioctl("analyze", "--use-kube=false", "--failure-threshold", "Warning", rules)
    policies = [r for r in yaml.safe_load_all(rules.read_text()) if r]
    peer, = [p for p in policies if p["kind"] == "PeerAuthentication"]
    rule, = [p for p in policies if p["kind"] == "DestinationRule"]
    namespace = peer["metadata"]["namespace"]
    require(namespace == rule["metadata"]["namespace"] and peer["spec"] == {"mtls": {"mode": "STRICT"}},
            "Expected namespace-wide STRICT PeerAuthentication")
    require(rule["spec"] == {"host": f"*.{namespace}.svc.cluster.local",
                             "trafficPolicy": {"tls": {"mode": "ISTIO_MUTUAL"}}},
            "Expected ISTIO_MUTUAL for the namespace without port or subset overrides")

    rendered = istioctl("manifest", "generate", "--cluster-specific=false", "-f", MANIFESTS / "pqc-operator.yaml")
    documents = [d for d in yaml.safe_load_all(rendered) if d]
    mesh, = [yaml.safe_load(d["data"]["mesh"]) for d in documents
             if d["kind"] == "ConfigMap" and "mesh" in d.get("data", {})]
    pilot, = [c for d in documents if d["kind"] == "Deployment"
              for c in d["spec"]["template"]["spec"]["containers"] if c["name"] == "discovery"]
    env = {e["name"]: e.get("value") for e in pilot["env"]}
    proxy = mesh["defaultConfig"]["proxyMetadata"]
    require(env["COMPLIANCE_POLICY"] == proxy["COMPLIANCE_POLICY"] == "pqc",
            "Missing PQC compliance policy on istiod or proxy")
    require(int(env["CITADEL_SELF_SIGNED_CA_RSA_KEY_SIZE"]) >= 3072
            and proxy["ECC_SIGNATURE_ALGORITHM"] == "ECDSA" and proxy["ECC_CURVE"] == "P384",
            "Expected RSA-3072+ CA generation and P-384 workload keys")
    require(mesh["meshMTLS"]["minProtocolVersion"] == mesh["tlsDefaults"]["minProtocolVersion"] == "TLSV1_3"
            and mesh["tlsDefaults"]["ecdhCurves"] == [GROUP], "Incorrect rendered TLS parameters")
    ns = yaml.safe_load((MANIFESTS / "obs-namespace.yaml").read_text())
    revision = ns["metadata"]["labels"]["istio.io/rev"]
    require(ns["metadata"]["name"] == namespace and "istio-injection" not in ns["metadata"]["labels"]
            and mesh["defaultConfig"]["discoveryAddress"].startswith(f"istiod-{revision}."),
            "Expected the OBS namespace to select the rendered control plane revision")
    # Supply all injector inputs and the explicit revision to avoid cluster discovery.
    injector, = [d["data"] for d in documents if d["kind"] == "ConfigMap"
                 and {"config", "values"}.issubset(d.get("data", {}))]
    with tempfile.TemporaryDirectory() as directory:
        files = Path(directory)
        for name in ("config", "values"):
            (files / name).write_text(injector[name])
        (files / "mesh").write_text(yaml.safe_dump(mesh))
        registry = MANIFESTS.parent / "kubernetes" / "registry.yml"
        auth = MANIFESTS.parents[2] / "obs-auth-service" / "deploy" / "kubernetes" / "auth.yml"
        for workload in [registry] + ([auth] if auth.exists() else []):
            injected = istioctl("kube-inject", "--revision", revision, "--meshConfigFile", files / "mesh",
                                "--injectConfigFile", files / "config", "--valuesFile", files / "values",
                                "-f", workload)
            resources = [r for r in yaml.safe_load_all(injected) if r]
            pod, = [r["spec"]["template"]["spec"] for r in resources if r["kind"] == "Deployment"]
            sidecar, = [c for c in pod["containers"] + pod.get("initContainers", []) if c["name"] == "istio-proxy"]
            values = {e["name"]: e.get("value") for e in sidecar["env"]}
            require(all(values.get(k) == proxy[k] for k in ("COMPLIANCE_POLICY", "ECC_CURVE", "ECC_SIGNATURE_ALGORITHM")),
                    f"Unexpected sidecar policy in {workload.name}")
            service, = [r["spec"] for r in resources if r["kind"] == "Service"]
            require(any(p["port"] == 9090 and p["name"].startswith("tcp-") for p in service["ports"]),
                    f"Application mTLS must pass through as TCP in {workload.name}")
    print(f"PASS offline rendering, injection and policies for {namespace}. Live sidecars were not queried.")


def check_socket(owner, direction):
    socket = owner.get("transportSocket", {})
    tls = socket.get("typedConfig", {})
    expected = "type.googleapis.com/envoy.extensions.transport_sockets.tls.v3." + direction + "TlsContext"
    require(socket.get("name") == "envoy.transport_sockets.tls" and tls.get("@type") == expected,
            f"{direction} has a plaintext or unrecognized transport socket")
    common = tls["commonTlsContext"]
    params = common["tlsParams"]
    require(params.get("tlsMinimumProtocolVersion") == params.get("tlsMaximumProtocolVersion") == "TLSv1_3",
            f"{direction} must explicitly require TLS 1.3")
    require(params.get("ecdhCurves") == [GROUP] and not params.get("compliancePolicies"),
            f"{direction} must allow only {GROUP} with no overriding TLS policy")
    require(any(s.get("name") == "default" for s in common.get("tlsCertificateSdsSecretConfigs", [])),
            f"{direction} missing the Istio workload identity")
    validation = common.get("combinedValidationContext", common)
    require(validation.get("validationContextSdsSecretConfig", {}).get("name") == "ROOTCA"
            and validation.get("defaultValidationContext", {}).get("trustChainVerification") != "ACCEPT_UNTRUSTED",
            f"{direction} missing Istio CA verification")
    if direction == "Downstream":
        require(tls.get("requireClientCertificate") is True, "Downstream client certificate is optional")


def check_clusters(clusters, host, port):
    matching = [c for c in clusters if c["name"].startswith(f"outbound|{port}|")
                and c["name"].endswith("|" + host)]
    require(any(c["name"] == f"outbound|{port}||{host}" for c in matching),
            f"No default outbound cluster for {host} port {port}")
    for cluster in matching:
        # An absent default socket allows plaintext on unmatched endpoints.
        check_socket(cluster, "Upstream")
        for match in cluster.get("transportSocketMatches", []):
            check_socket(match, "Upstream")
    return matching


def check_listeners(listeners, target_port):
    matched = False
    for listener in listeners:
        if listener.get("name") != "virtualInbound":
            continue
        # Envoy treats defaultFilterChain as unconditional when no named filter chain matches.
        if "defaultFilterChain" in listener:
            check_socket(listener["defaultFilterChain"], "Downstream")
        for chain in listener.get("filterChains", []):
            port = chain.get("filterChainMatch", {}).get("destinationPort")
            if port is None or port == target_port:
                # Include catch-all chains so PERMISSIVE plaintext cannot be overlooked.
                check_socket(chain, "Downstream")
                matched |= port == target_port
    require(matched, f"No inbound filter chain explicitly selecting workload port {target_port}")


def parse_stats(output, pod):
    # istioctl 1.32.2 adds a pod heading even for --output json.
    body = output.strip()
    if body.startswith("The result of pod "):
        heading, _, body = body.partition("\n")
        require(heading == f"The result of pod {pod}:", "Stats returned for an unexpected pod")
    return json.loads(body)


def check_stats(stats, clusters):
    for cluster in clusters:
        prefix = "cluster." + (cluster.get("altStatName") or cluster["name"]).replace(":", "_") + ".ssl."
        for category, expected in (("curves.", GROUP), ("versions.", "TLSv1.3")):
            key = prefix + category
            values = {item["name"][len(key):] for item in stats["stats"]
                      if item.get("name", "").startswith(key) and int(item["value"]) > 0}
            require(values == {expected}, f"Missing or unexpected {category[:-1]} counters for {cluster['name']}")


def inspect_route(options):
    host = f"{options.service}.{options.namespace}.svc.cluster.local"
    if options.mode == "live":
        scope = ["--context", options.context, "--namespace", options.namespace]
        source = [options.source_pod, *scope]
        destination = [options.destination_pod, *scope]
    else:
        source = ["--file", options.source_dump]
        destination = ["--file", options.destination_dump]
    clusters = json.loads(istioctl("proxy-config", "clusters", *source, "--fqdn", host,
                                  "--direction", "outbound", "--port", str(options.port), "-o", "json"))
    matching = check_clusters(clusters, host, options.port)
    listeners = json.loads(istioctl("proxy-config", "listeners", *destination, "--port", "15006", "-o", "json"))
    check_listeners(listeners, options.target_port or options.port)
    if options.mode == "live" and options.stats:
        output = istioctl("experimental", "envoy-stats", *source, "-o", "json")
        check_stats(parse_stats(output, options.source_pod), matching)
        print("PASS cumulative source cluster TLS counters")
    print(f"PASS {options.mode} xDS for {host} port {options.port}, mTLS 1.3 with {GROUP} only")


def active_proxies(pods):
    result = []
    for pod in pods["items"]:
        if pod["status"].get("phase") in ("Succeeded", "Failed"):
            continue
        name = pod["metadata"]["name"]
        spec = pod["spec"]
        require(not spec.get("hostNetwork"), f"{name} bypasses pod networking")
        proxies = [c for c in spec["containers"] + spec.get("initContainers", [])
                   if c["name"] == "istio-proxy"]
        require(len(proxies) == 1, f"{name} missing Istio sidecar")
        env = {e["name"]: e.get("value") for e in proxies[0].get("env", [])}
        require(env.get("COMPLIANCE_POLICY") == "pqc", f"{name} lacks COMPLIANCE_POLICY=pqc")
        require(env.get("ECC_SIGNATURE_ALGORITHM") == "ECDSA" and env.get("ECC_CURVE") == "P384",
                f"{name} missing P-384 workload key configuration")
        statuses = pod["status"].get("containerStatuses", []) + pod["status"].get("initContainerStatuses", [])
        require(any(c["name"] == "istio-proxy" and c.get("ready") for c in statuses),
                f"{name} proxy not ready")
        result.append(name)
    require(result, "No active pods in OBS namespace")
    return result


def check_mesh_routes(namespace, clusters, listeners):
    inbound = [listener for listener in listeners if listener.get("name") == "virtualInbound"]
    require(len(inbound) == 1, "Expected one virtualInbound listener")
    listener = inbound[0]
    chains = list(listener.get("filterChains", []))
    if "defaultFilterChain" in listener:
        chains.append(listener["defaultFilterChain"])
    count = 0
    for chain in chains:
        if (chain.get("name") == "virtualInbound-blackhole"
                and chain.get("filterChainMatch", {}).get("destinationPort") == 15006):
            continue
        check_socket(chain, "Downstream")
        count += 1
    require(count, "No inbound workload chains")
    suffix = f".{namespace}.svc.cluster.local"
    routes = set()
    for cluster in clusters:
        name = cluster["name"]
        if name.startswith("outbound|") and name.endswith(suffix):
            _, service_port, _, host = name.split("|", 3)
            routes.add((host, service_port))
    for host, service_port in sorted(routes):
        check_clusters(clusters, host, service_port)
    return len(routes)


def inspect_namespace(options):
    scope = ["--context", options.context, "--namespace", options.namespace]
    data = subprocess.run(["kubectl", *scope, "get", "pods", "-o", "json"], check=True,
                          stdout=subprocess.PIPE, text=True, timeout=60).stdout
    pods = active_proxies(json.loads(data))
    total = 0
    for pod in pods:
        clusters = json.loads(istioctl("proxy-config", "clusters", pod, *scope, "--direction", "outbound", "-o", "json"))
        listeners = json.loads(istioctl("proxy-config", "listeners", pod, *scope, "--port", "15006", "-o", "json"))
        try:
            count = check_mesh_routes(options.namespace, clusters, listeners)
        except ValueError as error:
            raise ValueError(f"{pod} {error}") from error
        total += count
        print(f"PASS {pod} inbound and {count} in-namespace outbound routes")
    require(total, "No in-namespace outbound clusters were found")
    print(f"PASS xDS on {len(pods)} sidecars in {options.namespace}")


def dns_label(value):
    if not re.fullmatch(r"[a-z0-9](?:[a-z0-9-]*[a-z0-9])?", value):
        raise argparse.ArgumentTypeError("expected a single Kubernetes DNS label")
    return value


def port(value):
    if not 0 < int(value) <= 65535:
        raise argparse.ArgumentTypeError("expected a valid TCP port")
    return int(value)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    modes = parser.add_subparsers(dest="mode")
    modes.add_parser("offline", help="validate manifests locally (default)")
    namespace = modes.add_parser("namespace", help="check every sidecar in a dedicated OBS namespace")
    namespace.add_argument("--context", required=True)
    namespace.add_argument("--namespace", type=dns_label, required=True)
    live = modes.add_parser("live", help="read the explicitly targeted Envoy sidecars")
    dumps = modes.add_parser("dumps", help="use saved Envoy config dumps offline")
    for mode in (live, dumps):
        mode.add_argument("--namespace", type=dns_label, required=True)
        mode.add_argument("--service", type=dns_label, required=True)
        mode.add_argument("--port", type=port, required=True)
        mode.add_argument("--target-port", type=port)
    live.add_argument("--context", required=True)
    live.add_argument("--source-pod", type=dns_label, required=True)
    live.add_argument("--destination-pod", type=dns_label, required=True)
    live.add_argument("--stats", action="store_true")
    dumps.add_argument("--source-dump", type=Path, required=True)
    dumps.add_argument("--destination-dump", type=Path, required=True)
    options = parser.parse_args()
    if options.mode in ("live", "namespace") and not options.context.strip():
        parser.error("an explicit Kubernetes context is required")
    try:
        if options.mode in (None, "offline"):
            offline()
        elif options.mode == "namespace":
            inspect_namespace(options)
        else:
            inspect_route(options)
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as error:
        sys.exit(f"FAIL {error}")


if __name__ == "__main__":
    main()
