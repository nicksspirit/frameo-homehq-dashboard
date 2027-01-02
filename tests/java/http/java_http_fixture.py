import os
import pathlib
import subprocess
import tempfile


ROOT = pathlib.Path(__file__).resolve().parents[3]
ANDROID_HOME = pathlib.Path(os.environ.get("ANDROID_HOME", "/opt/homebrew/share/android-commandlinetools"))
JSON_JAR = ROOT / "src/android/.deps/json-20240303.jar"
ANDROID_JAR = ANDROID_HOME / "platforms/android-34/android.jar"
OPENAPI_CLASSPATH = ROOT / "src/android/.deps/openapi/classpath"


class JavaHttpFixture:
    def __init__(self, trusted_now_ms=1772236800000, scripture_asset=None):
        self.trusted_now_ms = trusted_now_ms
        self.scripture_asset = scripture_asset

    def __enter__(self):
        self.directory = tempfile.TemporaryDirectory(prefix="homehq-http-contract-")
        output = pathlib.Path(self.directory.name)
        classpath = os.pathsep.join((str(JSON_JAR), str(ANDROID_JAR), OPENAPI_CLASSPATH.read_text().strip()))
        self.classpath = os.pathsep.join((str(output), classpath))
        subprocess.run(
            ["javac", "--release", "17", "-classpath", classpath,
             "-d", str(output),
             str(ROOT / "src/android/src/com/amoah/homehq/http/DashboardServer.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/http/HttpRequestParser.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/http/DashboardRouteCatalog.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/http/DashboardApiDispatcher.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/http/ScriptureEndpoint.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/scripture/ScripturePolicy.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/http/PhotoUploadServer.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/http/PhotoUploadMultipart.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/photos/PhotoUploadFailure.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/photos/PhotoUploadPolicy.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/todo/TodoFailure.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/todo/TodoTask.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/todo/TodoPolicy.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/shopping/ShoppingFailure.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/shopping/ShoppingPolicy.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/core/Result.java"),
             str(ROOT / "src/android/src/com/amoah/homehq/core/QueryValueDecoder.java"),
             str(ROOT / "tools/openapi/OpenApiResponseValidator.java"),
             str(pathlib.Path(__file__).with_name("ScripturePolicyContract.java")),
             str(pathlib.Path(__file__).parent / "android/database/SQLException.java"),
             str(pathlib.Path(__file__).with_name("DashboardServerFixture.java"))],
            check=True,
            cwd=ROOT,
            capture_output=True,
            text=True,
        )
        self.log_file = open(pathlib.Path(self.directory.name) / "server.log", "w")
        self.process = subprocess.Popen(
            ["java", "-classpath", self.classpath,
             "com.amoah.homehq.DashboardServerFixture", str(self.trusted_now_ms), str(output)],
            cwd=ROOT,
            env={**os.environ, **({"HOMEHQ_TEST_SCRIPTURE_ASSET": str(self.scripture_asset)}
                                  if self.scripture_asset is not None else {})},
            stdout=subprocess.PIPE,
            stderr=self.log_file,
            text=True,
        )
        line = self.process.stdout.readline().strip()
        if not line.startswith("READY "):
            log = (pathlib.Path(self.directory.name) / "server.log").read_text()
            raise RuntimeError(f"HTTP fixture did not start: {line} {log}")
        _, port, self.session, self.image_key = line.split()
        self.port = int(port)
        self.catalog = []
        while True:
            line = self.process.stdout.readline().strip()
            if line == "ENDCATALOG":
                break
            if not line.startswith("ROUTE "):
                raise RuntimeError(f"HTTP fixture route catalog did not start: {line}")
            self.catalog.append(line.removeprefix("ROUTE "))
        return self

    def __exit__(self, *_):
        self.process.terminate()
        try:
            self.process.wait(timeout=3)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait(timeout=3)
        self.log_file.close()
        self.directory.cleanup()

    def request(self, method, path, headers=None):
        import http.client

        connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=3)
        request_headers = {"Host": "127.0.0.1:8765"}
        request_headers.update(headers or {})
        connection.request(method, path, headers=request_headers)
        try:
            response = connection.getresponse()
            return response.status, {key.lower(): value for key, value in response.getheaders()}, response.read()
        except Exception as failure:
            log = (pathlib.Path(self.directory.name) / "server.log").read_text()
            raise AssertionError(f"HTTP server closed the connection: {log}") from failure
        finally:
            connection.close()

    def raw_request(self, request):
        import http.client
        import socket

        with socket.create_connection(("127.0.0.1", self.port), timeout=3) as connection:
            connection.sendall(request.encode("ascii"))
            response = http.client.HTTPResponse(connection)
            response.begin()
            return response.status, {key.lower(): value for key, value in response.getheaders()}, response.read()

    def api_headers(self, **overrides):
        headers = {"X-Home-HQ-Session": self.session}
        headers.update(overrides)
        return headers

    def validate_response(self, method, path, status, headers, body, expected_valid=True):
        from urllib.parse import urlsplit

        route = urlsplit(path).path
        result = subprocess.run(
            ["java", "-classpath", self.classpath, "com.amoah.homehq.http.OpenApiResponseValidator",
             str(ROOT / "src/android/openapi.json"), method, route, str(status), headers["content-type"]],
            input=body,
            capture_output=True,
            cwd=ROOT,
        )
        if expected_valid and result.returncode != 0:
            raise AssertionError(result.stderr.decode("utf-8", errors="replace"))
        if not expected_valid and result.returncode == 0:
            raise AssertionError("OpenAPI response validator accepted an invalid response")
