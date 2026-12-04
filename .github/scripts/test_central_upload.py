"""Offline contract tests: no registry, credential or release is used."""

import importlib.util
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("central_upload", Path(__file__).with_name("central_upload.py"))
central = importlib.util.module_from_spec(spec)
spec.loader.exec_module(central)
DEPLOYMENT = "28570f16-da32-4c14-bd2e-c1acc0782365"


class Response:
    def __init__(self, body, status=200):
        self.body, self.status = io.BytesIO(body), status

    def read(self, size):
        return self.body.read(size)


class Connection:
    def __init__(self, response):
        self.response, self.requests, self.headers, self.data = response, [], {}, bytearray()
        self.closed = False

    def putrequest(self, method, path): self.requests.append((method, path))
    def putheader(self, name, value): self.headers[name] = value
    def endheaders(self): pass
    def send(self, data): self.data.extend(data)
    def request(self, method, path, body, headers):
        self.requests.append((method, path))
        self.headers.update(headers)
    def getresponse(self): return self.response
    def close(self): self.closed = True


class UploadTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.bundle = Path(self.temp.name, "bundle.zip")
        self.bundle.write_bytes(b"opaque signed bundle; never executed")

    def call(self, responses, version="1.2.3", **options):
        self.connections = [Connection(r) for r in responses]
        pending = iter(self.connections)
        def connect(host, timeout):
            self.assertEqual(host, "central.sonatype.com")
            self.assertEqual(timeout, 60)
            return next(pending)
        with patch.dict(os.environ, {}, clear=True):
            return central.upload(self.bundle, version, "dummy-user", "dummy-password",
                                  connect=connect, sleep=lambda _: None, **options)

    def test_uploads_bytes_and_waits_for_validation_without_publishing(self):
        result = self.call([Response(DEPLOYMENT.encode(), 201),
                            Response(b'{"deploymentState":"VALIDATING"}'),
                            Response(b'{"deploymentState":"VALIDATED"}')])
        self.assertEqual(result, DEPLOYMENT)
        first = self.connections[0]
        self.assertIn("publishingType=USER_MANAGED", first.requests[0][1])
        self.assertIn(self.bundle.read_bytes(), first.data)
        self.assertEqual(int(first.headers["Content-Length"]), len(first.data))
        self.assertTrue(all(c.closed for c in self.connections))
        self.assertTrue(all("/publisher/deployment/" not in path for c in self.connections for _, path in c.requests))

    def test_redirect_does_not_forward_credentials(self):
        with self.assertRaisesRegex(ValueError, "HTTP 302"):
            self.call([Response(b"sensitive reflected body", 302)])
        self.assertTrue(self.connections[0].closed)

    def test_accepts_the_prerelease_version_allowed_by_preparation(self):
        self.call([Response(DEPLOYMENT.encode()), Response(b'{"deploymentState":"VALIDATED"}')],
                  version="1.2.3-RC-1")
        self.assertIn("name=mohs-1.2.3-RC-1", self.connections[0].requests[0][1])

    def test_failed_validation_is_not_success(self):
        with self.assertRaisesRegex(ValueError, "validation failed"):
            self.call([Response(DEPLOYMENT.encode()), Response(b'{"deploymentState":"FAILED"}')])

    def test_pending_validation_has_a_finite_deadline(self):
        with self.assertRaisesRegex(ValueError, "timed out"):
            self.call([Response(DEPLOYMENT.encode()), Response(b'{"deploymentState":"PENDING"}')], attempts=1)

    def test_rejects_invalid_deployment_identifier(self):
        with self.assertRaises(ValueError):
            self.call([Response(b"../../another-origin")])

    def test_rejects_snapshot_or_query_injection_before_network(self):
        for version in ("1.2.3-SNAPSHOT", "1.2.3&publishingType=AUTOMATIC"):
            with self.subTest(version=version), self.assertRaises(ValueError):
                central.upload(self.bundle, version, "dummy", "dummy", connect=lambda *_a, **_k: self.fail("network"))

    def test_rejects_oversize_response(self):
        with patch.object(central, "MAX_RESPONSE", 16), self.assertRaisesRegex(ValueError, "size limit"):
            self.call([Response(b"x" * 17)])

    def test_rejects_empty_bundle(self):
        self.bundle.write_bytes(b"")
        with self.assertRaisesRegex(ValueError, "nonempty regular"):
            self.call([Response(b"unused")])


if __name__ == "__main__":
    unittest.main()
