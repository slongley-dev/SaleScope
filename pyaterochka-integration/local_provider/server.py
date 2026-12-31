#!/usr/bin/env python3
"""Локальный провайдер «Пятёрочки» без обхода ServicePipe на клиенте.

Клиент (в т.ч. Codex-код) ходит сюда обычным GET: без cookies, без Referer,
без %2F-хаков, без обработки 307. Сервер сам:
  - добавляет cookies-тройку {spid, spsc, spjser} и полный browser UA;
  - добавляет Referer (снимает правило WAF для /api/catalog/*);
  - обрабатывает ротацию spsc (307) и сохраняет новые cookies в sp_cookies.txt;
  - при WAF-403 запускает `node sp_challenge.js` (регенерация cookie) и повторяет;
  - кэширует GET-ответы на диск (cache/) и отдаёт их даже при недоступном апстриме.

Эндпоинты зеркалируют 5d.5ka.ru один в один — клиенту достаточно сменить base URL:
  http://127.0.0.1:8787   (или https://127.0.0.1:8787 с --ssl)

  GET /api/shops/v1/shops/find-closest?lat=&lon=
  GET /api/shops/v1/shops/{sap_code}
  GET /api/catalog/v3/listing?store_id=&mode=store&type=...&category_id=&order_by=
  GET /api/catalog/v3/stores/{sap_code}/categories?mode=store
  GET /api/catalog/v2/stores/{sap_code}/products/{plu}?mode=store
  GET /api/<любой путь> — прозрачный прокси на апстрим.

Запуск:  python3 server.py [--port 8787] [--ssl]
Зависимости: requests (pip), node (только для перегенерации cookies при 403).
"""
import argparse
import hashlib
import json
import os
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, urlencode, urlparse

import requests

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)  # pyaterochka-integration/
UPSTREAM = 'https://5d.5ka.ru/api/'
UA = ('Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 '
      '(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36')
REFERER = 'https://5ka.ru/'
COOKIE_FILE = os.path.join(ROOT, 'sp_cookies.txt')
CACHE_DIR = os.path.join(HERE, 'cache')
USE = ('spid', 'spsc', 'spjser')  # spjs — «яд» ServicePipe, не отправляем
TTL = 900  # 15 минут на любой ответ

_cache_lock = threading.Lock()
_cookie_lock = threading.Lock()
_session = None


# ---------- cookies ----------

def load_cookies():
    jar = {}
    try:
        for line in open(COOKIE_FILE):
            if line.startswith('#') or not line.strip():
                continue
            parts = line.rstrip('\n').split('\t')
            if len(parts) >= 7 and parts[5] in USE:
                jar[parts[5]] = parts[6].strip()
    except OSError:
        pass
    return jar


def save_cookies(jar):
    lines = ['# Netscape HTTP Cookie File']
    for k in USE:
        if k in jar:
            lines.append(f'.5ka.ru\tTRUE\t/\tTRUE\t2000000000\t{k}\t{jar[k]}')
    with open(COOKIE_FILE, 'w') as f:
        f.write('\n'.join(lines) + '\n')


def refresh_challenge():
    """Регенерация cookies через эмулятор ServicePipe (node sp_challenge.js)."""
    with _cookie_lock:
        script = os.path.join(ROOT, 'sp_challenge.js')
        t0 = time.time()
        r = subprocess.run(['node', script], capture_output=True, text=True, timeout=90)
        print(f'[waf] node sp_challenge.js: rc={r.returncode} за {time.time()-t0:.1f}s; '
              f'stderr: {r.stderr[:200]!r}')
        return r.returncode == 0


def get_session(rebuild=False):
    global _session
    if _session is None or rebuild:
        if _session is not None:
            _session.close()  # рвём keep-alive соединения — «отравленная» TLS-сессия
        s = requests.Session()
        s.trust_env = False  # не тащить системные proxy
        s.headers.update({'User-Agent': UA, 'Referer': REFERER})
        s.cookies.update(load_cookies())
        _session = s
    return _session


def upstream_get(path, query):
    """GET апстрима с WAF-обходом. Возвращает (status, content_type, body_bytes)."""
    url = UPSTREAM + path.lstrip('/')
    if query:
        url += '?' + query
    for attempt in range(6):
        s = get_session()
        t0 = time.time()
        r = s.get(url, allow_redirects=False, timeout=25)
        if r.status_code == 307:  # ротация spsc
            for name, val in r.cookies.items():
                s.cookies.set(name, val, domain='.5ka.ru')
            jar = {k: v for k, v in s.cookies.get_dict().items() if k in USE}
            save_cookies(jar)
            print(f'[up] попытка {attempt}: [307] ротация spsc')
            continue
        if r.status_code == 403 and 'Проблемы со связью'.encode() in r.content:
            # cookies протухли — перегенерируем, пересоздаём сессию (та же TLS-сессия
            # после 403 остаётся «отравленной» для WAF) и повторяем
            print(f'[waf] попытка {attempt}: 403, перегенерирую cookies…')
            if refresh_challenge():
                get_session(rebuild=True)
                continue
            print('[waf] node sp_challenge.js упал, отдаю 403 клиенту')
            return 403, 'text/html; charset=utf-8', r.text.encode()
        jar = {k: v[:12] for k, v in s.cookies.get_dict().items()}
        print(f'[up] попытка {attempt}: [{r.status_code}] за {time.time()-t0:.1f}s куки={jar}')
        return r.status_code, r.headers.get('Content-Type', 'application/json'), r.content
    return 504, 'text/plain', b'upstream retries exhausted (307-loop)'


# ---------- кэш ----------

def cache_path(key):
    return os.path.join(CACHE_DIR, key + '.json')


def cache_get(key):
    try:
        with open(cache_path(key)) as f:
            rec = json.load(f)
        if rec['expires'] > time.time():
            return rec
    except (OSError, ValueError, KeyError):
        pass
    return None


def cache_put(key, status, ctype, body):
    os.makedirs(CACHE_DIR, exist_ok=True)
    rec = {'expires': time.time() + TTL, 'status': status, 'ctype': ctype,
           'body': body.decode('latin-1')}
    tmp = cache_path(key) + '.tmp'
    with open(tmp, 'w') as f:
        json.dump(rec, f)
    os.replace(tmp, cache_path(key))


# ---------- HTTP-сервер ----------

class Handler(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'

    def log_message(self, fmt, *args):  # тихий лог в stdout
        print(f'[{time.strftime("%H:%M:%S")}] {self.address_string()} {fmt % args}')

    def do_GET(self):
        parsed = urlparse(self.path)
        path = parsed.path
        query = parsed.query

        if path in ('/health', '/'):
            self._send(200, 'application/json', b'{"ok": true}')
            return
        if not path.startswith('/api/'):
            self._send(404, 'text/plain', f'not found: {path} (используйте /api/...)'.encode())
            return

        key = hashlib.sha256((path + '?' + query).encode()).hexdigest()[:32]
        with _cache_lock:
            rec = cache_get(key)
        if rec:
            self._send(rec['status'], rec['ctype'], rec['body'].encode('latin-1'), cached=True)
            return

        status, ctype, body = upstream_get(path[len('/api'):], query)
        if status in (200, 400, 404, 422):  # кэшируем только боевые ответы
            with _cache_lock:
                cache_put(key, status, ctype, body)
        self._send(status, ctype, body)

    def _send(self, status, ctype, body, cached=False):
        self.send_response(status)
        self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(body)))
        self.send_header('X-Provider', 'cached' if cached else 'live')
        self.send_header('Access-Control-Allow-Origin', '*')
        self.end_headers()
        self.wfile.write(body)


def make_ssl(args):
    cert = os.path.join(HERE, 'cert.pem')
    key = os.path.join(HERE, 'key.pem')
    if not (os.path.exists(cert) and os.path.exists(key)):
        subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes',
                        '-keyout', key, '-out', cert, '-days', '365', '-subj', '/CN=localhost'],
                       check=True, capture_output=True)
        print('сгенерирован самоподписанный сертификат cert.pem/key.pem')
    import ssl
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(cert, key)
    return ctx


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--port', type=int, default=8787)
    ap.add_argument('--host', default='127.0.0.1')
    ap.add_argument('--ssl', action='store_true', help='HTTPS с самоподписанным сертификатом')
    args = ap.parse_args()

    srv = ThreadingHTTPServer((args.host, args.port), Handler)
    if args.ssl:
        srv.socket = make_ssl(args).wrap_socket(srv.socket, server_side=True)
    scheme = 'https' if args.ssl else 'http'
    print(f'Провайдер Пятёрочки: {scheme}://{args.host}:{args.port}/api/ '
          f'(апстрим {UPSTREAM}, TTL {TTL}s)')
    srv.serve_forever()


if __name__ == '__main__':
    main()