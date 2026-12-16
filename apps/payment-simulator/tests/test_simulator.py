import json
import sys
import threading
import unittest
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import simulator  # noqa: E402

REFERENCE = "PAY-0123456789ABCDEF0123"
RETURN = "http://localhost:5173/purchases/abc"


class FakeProvider(BaseHTTPRequestHandler):
    """Faz o papel do Keycloak (token) e da API (callback)."""
    token_requests = 0
    callbacks: list = []
    callback_status = 200

    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        if self.path.endswith("/token"):
            FakeProvider.token_requests += 1
            return self._json(200, {"access_token": "token-do-simulador", "expires_in": 300})
        FakeProvider.callbacks.append((self.headers["Authorization"], json.loads(body)))
        return self._json(FakeProvider.callback_status, {"outcome": "APPLIED"})

    def _json(self, status, payload):
        data = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


class SimulatorTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.fake = ThreadingHTTPServer(("127.0.0.1", 0), FakeProvider)
        threading.Thread(target=cls.fake.serve_forever, daemon=True).start()
        fake_url = f"http://127.0.0.1:{cls.fake.server_port}"
        settings = simulator.Settings(api_url=fake_url, token_url=f"{fake_url}/token", port=0,
                                      allowed_return_origins=["http://localhost:5173"])
        cls.server = simulator.serve(settings)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.base = f"http://127.0.0.1:{cls.server.server_port}"
        cls.opener = urllib.request.build_opener(NoRedirect)

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.fake.shutdown()

    def setUp(self):
        FakeProvider.callbacks = []
        FakeProvider.callback_status = 200

    def get(self, **params):
        try:
            with urllib.request.urlopen(f"{self.base}/checkout?{urllib.parse.urlencode(params)}") as response:
                return response.status, response.read().decode()
        except urllib.error.HTTPError as error:
            return error.code, error.read().decode()

    def post(self, **form):
        try:
            with self.opener.open(f"{self.base}/checkout", data=urllib.parse.urlencode(form).encode()) as response:
                return response.status, response.headers
        except urllib.error.HTTPError as error:
            return error.code, error.headers

    def test_checkout_page_shows_amount_and_choices(self):
        status, body = self.get(reference=REFERENCE, amount="40.00", currency="EUR", **{"return": RETURN})
        self.assertEqual(status, 200)
        self.assertIn("40.00 EUR", body)
        self.assertIn("Confirmar pagamento", body)

    def test_rejects_return_to_another_site(self):
        status, _ = self.get(reference=REFERENCE, amount="40.00", currency="EUR",
                             **{"return": "https://evil.example/roubo"})
        self.assertEqual(status, 400)
        status, _ = self.post(reference=REFERENCE, result="CONFIRMED", **{"return": "https://evil.example/"})
        self.assertEqual(status, 400)
        self.assertEqual(FakeProvider.callbacks, [])

    def test_rejects_invalid_reference_or_result(self):
        self.assertEqual(self.get(reference="<script>", amount="1", currency="EUR", **{"return": RETURN})[0], 400)
        self.assertEqual(self.post(reference=REFERENCE, result="MAYBE", **{"return": RETURN})[0], 400)

    def test_confirm_sends_authenticated_callback_and_redirects_back(self):
        status, headers = self.post(reference=REFERENCE, result="CONFIRMED", **{"return": RETURN})
        self.assertEqual(status, 303)
        self.assertEqual(headers["Location"], RETURN)
        authorization, event = FakeProvider.callbacks[0]
        self.assertEqual(authorization, "Bearer token-do-simulador")
        self.assertEqual(event["providerReference"], REFERENCE)
        self.assertEqual(event["result"], "CONFIRMED")

    def test_each_payment_uses_a_new_event_id_and_reuses_the_token(self):
        before = FakeProvider.token_requests
        self.post(reference=REFERENCE, result="DECLINED", **{"return": RETURN})
        self.post(reference=REFERENCE, result="DECLINED", **{"return": RETURN})
        ids = {event["eventId"] for _, event in FakeProvider.callbacks}
        self.assertEqual(len(ids), 2)
        self.assertLessEqual(FakeProvider.token_requests - before, 1)

    def test_api_failure_keeps_the_user_on_the_provider(self):
        FakeProvider.callback_status = 503
        status, _ = self.post(reference=REFERENCE, result="CONFIRMED", **{"return": RETURN})
        self.assertEqual(status, 502)


if __name__ == "__main__":
    unittest.main()
