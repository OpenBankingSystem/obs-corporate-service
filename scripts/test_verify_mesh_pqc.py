"""Run with ISTIOCTL set to istioctl 1.32.2. No Kubernetes access is used."""
import json
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("verify-mesh-pqc.py")
CHECK = runpy.run_path(str(SCRIPT))
HOST = "obs-auth-service.obs.svc.cluster.local"
CLUSTER = f"outbound|9090||{HOST}"


def socket(direction):
    context = {
        "@type": f"type.googleapis.com/envoy.extensions.transport_sockets.tls.v3.{direction}TlsContext",
        "common_tls_context": {
            "tls_params": {"tls_minimum_protocol_version": "TLSv1_3",
                           "tls_maximum_protocol_version": "TLSv1_3", "ecdh_curves": ["X25519MLKEM768"]},
            "tls_certificate_sds_secret_configs": [{"name": "default"}],
            "combined_validation_context": {"default_validation_context": {},
                                             "validation_context_sds_secret_config": {"name": "ROOTCA"}},
        },
    }
    if direction == "Downstream":
        context["require_client_certificate"] = True
    return {"name": "envoy.transport_sockets.tls", "typed_config": context}


def dump(kind, **fields):
    return json.dumps({"configs": [{"@type": f"type.googleapis.com/envoy.admin.v3.{kind}ConfigDump", **fields}]})


class MeshDumps(unittest.TestCase):
    """Exercise the actual istioctl protobuf conversion from /config_dump to CLI JSON."""

    def setUp(self):
        self.cluster = {"@type": "type.googleapis.com/envoy.config.cluster.v3.Cluster", "name": CLUSTER,
                        "transport_socket": socket("Upstream")}
        self.chains = [
            {"filter_chain_match": {"destination_port": 15006}, "name": "virtualInbound-blackhole"},
            {"filter_chain_match": {"destination_port": 9191}, "transport_socket": socket("Downstream")},
            {"transport_socket": socket("Downstream")},
        ]
        self.listener = {"@type": "type.googleapis.com/envoy.config.listener.v3.Listener", "name": "virtualInbound",
                         "address": {"socket_address": {"address": "0.0.0.0", "port_value": 15006}},
                         "filter_chains": self.chains}

    def verify(self, failure=None):
        with tempfile.TemporaryDirectory() as tmp:
            source, dest = Path(tmp) / "out.json", Path(tmp) / "in.json"
            source.write_text(dump("Clusters", dynamic_active_clusters=[{"cluster": self.cluster}]))
            dest.write_text(dump("Listeners", dynamic_listeners=[{"active_state": {"listener": self.listener}}]))
            result = subprocess.run([sys.executable, SCRIPT, "dumps", "--namespace", "obs",
                                     "--service", "obs-auth-service", "--port", "9090", "--target-port", "9191",
                                     "--source-dump", source, "--destination-dump", dest],
                                    capture_output=True, text=True, timeout=30)
        if failure is None:
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("PASS dumps", result.stdout)
        else:
            self.assertEqual(result.returncode, 1, result.stderr)
            self.assertIn(failure, result.stderr)

    def test_strict_route_and_other_port_blackhole(self):
        self.verify()

    def test_namespace_includes_other_services_and_other_ports(self):
        with tempfile.TemporaryDirectory() as tmp:
            source, dest = Path(tmp) / "out.json", Path(tmp) / "in.json"
            second = dict(self.cluster, name="outbound|443||obs-loan-service.obs.svc.cluster.local")
            source.write_text(dump("Clusters", dynamic_active_clusters=[{"cluster": c} for c in (self.cluster, second)]))
            dest.write_text(dump("Listeners", dynamic_listeners=[{"active_state": {"listener": self.listener}}]))
            clusters = json.loads(CHECK["istioctl"]("proxy-config", "clusters", "--file", source, "-o", "json"))
            listeners = json.loads(CHECK["istioctl"]("proxy-config", "listeners", "--file", dest, "-o", "json"))
        verify = CHECK["check_mesh_routes"]
        self.assertEqual(verify("obs", clusters, listeners), 2)
        other = next(c for c in clusters if "obs-loan" in c["name"])
        other["transportSocketMatches"] = [{"transportSocket": {"name": "envoy.transport_sockets.raw_buffer"}}]
        with self.assertRaisesRegex(ValueError, "Upstream has a plaintext"):
            verify("obs", clusters, listeners)
        listeners[0]["filterChains"].append({"filterChainMatch": {"destinationPort": 8080}})
        with self.assertRaisesRegex(ValueError, "Downstream has a plaintext"):
            verify("obs", clusters, listeners)

    def test_extra_classical_group(self):
        common = self.cluster["transport_socket"]["typed_config"]["common_tls_context"]
        common["tls_params"]["ecdh_curves"].append("X25519")
        self.verify("Upstream must allow only")

    def test_plaintext_endpoint_override(self):
        self.cluster["transport_socket_matches"] = [
            {"name": "plaintext", "transport_socket": {"name": "envoy.transport_sockets.raw_buffer"}}]
        self.verify("Upstream has a plaintext")

    def test_tls12_on_inbound_port(self):
        common = self.chains[1]["transport_socket"]["typed_config"]["common_tls_context"]
        common["tls_params"]["tls_minimum_protocol_version"] = "TLSv1_2"
        self.verify("Downstream must explicitly require TLS 1.3")

    def test_no_client_certificate(self):
        self.chains[1]["transport_socket"]["typed_config"]["require_client_certificate"] = False
        self.verify("Downstream client certificate is optional")

    def test_untrusted_chain_accepted(self):
        common = self.cluster["transport_socket"]["typed_config"]["common_tls_context"]
        default = common["combined_validation_context"]["default_validation_context"]
        default["trust_chain_verification"] = "ACCEPT_UNTRUSTED"
        self.verify("Upstream missing Istio CA verification")

    def test_plaintext_catchall(self):
        self.chains.append({"name": "passthrough"})
        self.verify("Downstream has a plaintext")

    def test_plaintext_default(self):
        self.listener["default_filter_chain"] = {"name": "default"}
        self.verify("Downstream has a plaintext")

    def test_no_port_specific_chain(self):
        del self.chains[1]
        self.verify("No inbound filter chain")

    def test_missing_destination(self):
        self.cluster["name"] = CLUSTER + ".other"
        self.verify("No default outbound cluster")


class NamespacePods(unittest.TestCase):
    def test_checks_every_pod_including_native_sidecars(self):
        proxy = {"name": "istio-proxy", "env": [
            {"name": "COMPLIANCE_POLICY", "value": "pqc"},
            {"name": "ECC_SIGNATURE_ALGORITHM", "value": "ECDSA"},
            {"name": "ECC_CURVE", "value": "P384"}]}
        pod = {"metadata": {"name": "account"}, "spec": {"containers": [proxy]},
               "status": {"containerStatuses": [{"name": "istio-proxy", "ready": True}]}}
        other = {"metadata": {"name": "access"}, "spec": {"containers": [], "initContainers": [proxy]},
                 "status": {"initContainerStatuses": [{"name": "istio-proxy", "ready": True}]}}
        pods = {"items": [pod, other, {"status": {"phase": "Succeeded"}}]}
        inspect = CHECK["active_proxies"]
        self.assertEqual(inspect(pods), ["account", "access"])
        other["spec"]["initContainers"] = []
        with self.assertRaisesRegex(ValueError, "access missing Istio sidecar"):
            inspect(pods)
        other["spec"]["initContainers"] = [{"name": "istio-proxy"}]
        with self.assertRaisesRegex(ValueError, "access lacks COMPLIANCE_POLICY"):
            inspect(pods)
        with self.assertRaisesRegex(ValueError, "No active pods"):
            inspect({"items": []})


class EnvoyStats(unittest.TestCase):
    def test_proxy_counters(self):
        stats = {"stats": [{"name": "cluster.test.ssl." + key, "value": value}
                           for key, value in [("curves.X25519MLKEM768", 2), ("versions.TLSv1.3", 2),
                                              ("curves.X25519", 0)]]}
        clusters = [{"name": CLUSTER, "altStatName": "test"}]
        for heading in ("", "\nThe result of pod corporate-abc:\n\n"):
            parsed = CHECK["parse_stats"](heading + json.dumps(stats), "corporate-abc")
            CHECK["check_stats"](parsed, clusters)
        stats["stats"][-1]["value"] = 1
        with self.assertRaisesRegex(ValueError, "curves"):
            CHECK["check_stats"](stats, clusters)
        with self.assertRaisesRegex(ValueError, "curves"):
            CHECK["check_stats"]({"stats": []}, clusters)

    def test_wrong_pod_heading(self):
        with self.assertRaisesRegex(ValueError, "unexpected pod"):
            CHECK["parse_stats"]("The result of pod other:\n{}", "corporate-abc")


if __name__ == "__main__":
    unittest.main()
