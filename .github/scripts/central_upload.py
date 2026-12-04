#!/usr/bin/env python3
"""Upload an already signed bundle for manual publication; never execute its contents."""

import argparse
import base64
import http.client
import importlib.util
import json
import os
from pathlib import Path
import secrets
import stat
import sys
import time
import uuid

HOST = "central.sonatype.com"
MAX_BUNDLE = 512 * 1024 * 1024
MAX_RESPONSE = 1024 * 1024
# Isolated Python deliberately excludes the script directory from sys.path.
# Load only this sibling from the reviewed checkout, never from build output.
_spec = importlib.util.spec_from_file_location("mohs_release", Path(__file__).with_name("release.py"))
_release = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(_release)


def read_response(connection):
    response = connection.getresponse()
    body = response.read(MAX_RESPONSE + 1)
    if len(body) > MAX_RESPONSE:
        raise ValueError("Central response exceeds the size limit")
    if response.status < 200 or response.status >= 300:
        # Do not print response bodies: a proxy/server may echo credential headers.
        raise ValueError(f"Central returned HTTP {response.status}; inspect the Portal")
    return body


def upload(bundle, version, username, password, *, connect=http.client.HTTPSConnection,
           sleep=time.sleep, attempts=90):
    _release.validate_version(version)
    if not username or not password:
        raise ValueError("Central credentials are required")
    if bundle.is_symlink():
        raise ValueError("Bundle must not be a symlink")
    token = base64.b64encode(f"{username}:{password}".encode()).decode("ascii")
    authorization = {"Authorization": f"Bearer {token}"}
    boundary = "mohs-" + secrets.token_hex(16)
    prefix = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"bundle\"; "
              'filename="mohs-central.zip"\r\nContent-Type: application/octet-stream\r\n\r\n').encode()
    suffix = f"\r\n--{boundary}--\r\n".encode()
    connection = connect(HOST, timeout=60)
    try:
        with bundle.open("rb") as source:
            info = os.fstat(source.fileno())
            if not stat.S_ISREG(info.st_mode) or not 0 < info.st_size <= MAX_BUNDLE:
                raise ValueError("Bundle must be a nonempty regular file within 512 MiB")
            # Fixed HTTPS origin and no redirect handling keep credentials on Central.
            connection.putrequest("POST", "/api/v1/publisher/upload?publishingType=USER_MANAGED&name=mohs-" + version)
            connection.putheader("Authorization", authorization["Authorization"])
            connection.putheader("Content-Type", "multipart/form-data; boundary=" + boundary)
            connection.putheader("Content-Length", str(len(prefix) + info.st_size + len(suffix)))
            connection.endheaders()
            connection.send(prefix)
            remaining = info.st_size
            while remaining:
                chunk = source.read(min(1024 * 1024, remaining))
                if not chunk:
                    raise ValueError("Bundle changed while uploading")
                connection.send(chunk)
                remaining -= len(chunk)
            if source.read(1):
                raise ValueError("Bundle changed while uploading")
            connection.send(suffix)
            deployment = str(uuid.UUID(read_response(connection).decode("ascii").strip()))
    finally:
        connection.close()

    # Record the ID immediately so an interrupted validation can be inspected without reuploading.
    print(f"Central deployment: {deployment}")
    if output := os.environ.get("GITHUB_OUTPUT"):
        with open(output, "a", encoding="utf-8") as destination:
            destination.write(f"deployment-id={deployment}\n")
    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(summary, "a", encoding="utf-8") as destination:
            destination.write(f"Central deployment: `{deployment}` (manual publication).\n")

    for attempt in range(attempts):
        connection = connect(HOST, timeout=60)
        try:
            connection.request("POST", "/api/v1/publisher/status?id=" + deployment,
                               body=b"", headers=authorization)
            status = json.loads(read_response(connection))
        finally:
            connection.close()
        state = status.get("deploymentState")
        if state == "VALIDATED":
            print("Central validation passed. Publication remains a manual Portal action.")
            return deployment
        if state == "FAILED":
            raise ValueError(f"Central validation failed for {deployment}; inspect the Portal")
        if state not in ("PENDING", "VALIDATING"):
            raise ValueError(f"Unexpected Central deployment state for {deployment}; inspect the Portal")
        if attempt + 1 < attempts:
            sleep(10)
    raise ValueError(f"Central validation timed out for {deployment}; inspect before retrying")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", type=Path, required=True)
    parser.add_argument("--version", required=True)
    args = parser.parse_args()
    try:
        upload(args.bundle, args.version, os.environ.get("CENTRAL_USERNAME", ""),
               os.environ.get("CENTRAL_PASSWORD", ""))
    except (ValueError, OSError, http.client.HTTPException) as error:
        print(f"Central upload failed: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
