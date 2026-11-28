"""Forward Telegram long polling updates to the existing local binding webhook.

Run one instance per bot, with the same environment as the Spring application.
No third-party Python packages are required.
"""

import argparse
import json
import os
import re
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


class DeliveryError(Exception):
    """A safe diagnostic which never includes request URLs, tokens or bodies."""


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def post(url, body, headers=None, timeout=40):
    request = Request(url, json.dumps(body).encode(),
                      {"Content-Type": "application/json", **(headers or {})})
    try:
        with build_opener(NoRedirect).open(request, timeout=timeout) as response:
            data = response.read()
            return json.loads(data) if data else None
    except HTTPError as error:
        raise DeliveryError(f"HTTP {error.code}") from None
    except (URLError, OSError, ValueError):
        raise DeliveryError("Connection failed or invalid JSON response") from None


class Poller:
    def __init__(self, token, secret, base):
        self.api = f"https://api.telegram.org/bot{token}/"
        self.webhook = base.rstrip("/") + "/api/v1/integrations/telegram/webhook"
        self.secret = secret
        self.offset = 0

    def telegram(self, method, body):
        response = post(self.api + method, body)
        if not isinstance(response, dict) or response.get("ok") is not True:
            raise DeliveryError("Telegram rejected the request")
        return response["result"]

    def prepare(self, username):
        bot = self.telegram("getMe", {})
        if bot.get("username", "").lower() != username.lower():
            raise DeliveryError("TELEGRAM_BOT_USERNAME does not match the bot token")
        if self.telegram("getWebhookInfo", {}).get("url"):
            raise DeliveryError("This bot already has a webhook. Use a separate local bot.")

    def poll_once(self):
        updates = self.telegram("getUpdates", {
            "offset": self.offset, "timeout": 25, "allowed_updates": ["message"],
        })
        for update in updates:
            try:
                reply = post(self.webhook, update,
                             {"X-Telegram-Bot-Api-Secret-Token": self.secret}, timeout=10)
            except DeliveryError as error:
                raise DeliveryError(f"Local backend: {error}") from None
            # Only acknowledge updates accepted by the backend; retry failures.
            self.offset = update["update_id"] + 1
            if reply and reply.get("method") == "sendMessage":
                try:
                    self.telegram("sendMessage", {
                        "chat_id": reply["chat_id"], "text": reply["text"],
                    })
                except DeliveryError as error:
                    # Binding is already committed. The UI can confirm it.
                    print(f"Binding saved, confirmation message failed: {error}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="http://127.0.0.1:" + os.getenv("PORT", "8080"))
    args = parser.parse_args()
    parsed = urlsplit(args.base)
    if (parsed.scheme != "http" or parsed.hostname not in {"127.0.0.1", "localhost", "::1"}
            or parsed.username or parsed.password or parsed.query or parsed.fragment
            or parsed.path not in {"", "/"}):
        parser.error("--base must be a local HTTP origin, for example http://127.0.0.1:8080")
    names = ("TELEGRAM_BOT_TOKEN", "TELEGRAM_WEBHOOK_SECRET", "TELEGRAM_BOT_USERNAME")
    values = [os.getenv(name, "").strip() for name in names]
    for name, value in zip(names, values):
        if not value or "CHANGE_ME" in value:
            parser.error(f"Set {name} first (load .env.ps1 in this terminal)")
    token, secret, username = values
    if not re.fullmatch(r"[0-9]+:[A-Za-z0-9_-]+", token):
        parser.error("Invalid TELEGRAM_BOT_TOKEN format")
    poller = Poller(token, secret, args.base)
    try:
        poller.prepare(username)
    except DeliveryError as error:
        parser.exit(1, f"Telegram setup failed: {error}\n")
    print("Telegram polling started. Keep this terminal open; Ctrl+C to stop.", flush=True)
    while True:
        try:
            poller.poll_once()
        except DeliveryError as error:
            print(f"Retry in 5 seconds: {error}", flush=True)
            time.sleep(5)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\nTelegram polling stopped.")
