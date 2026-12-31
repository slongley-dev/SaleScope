#!/usr/bin/env python3
"""Клиент Pyaterochka API (5d.5ka.ru): ServicePipe cookies + авто-307 + полный сценарий скидок.

WAF-рецепт (RESEARCH.md §8):
  - cookies-тройка {spid, spsc, spjser} (spjs — «яд», не отправлять);
  - полный browser UA;
  - Referer (любое значение) — обязателен для literal-пути /api/catalog/*;
    обход без Referer — кодировать слэши: catalog%2Fv3%2Flisting;
  - X-SIGN и прочие app-заголовки НЕ обязательны для shops/* и catalog/*.
"""
import subprocess, json, os, urllib.parse

UA = 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36'
REFERER = 'https://5ka.ru/'
HERE = os.path.dirname(os.path.abspath(__file__))
COOKIE_FILE = os.path.join(HERE, 'sp_cookies.txt')
USE = ('spid', 'spsc', 'spjser')  # spjs ломает /api — не включаем
BASE = 'https://5d.5ka.ru/api/'
HDR_FILE = os.path.join(HERE, '_client_hdrs')
BODY_FILE = os.path.join(HERE, '_client_body')


def load_cookies():
    cookies = {}
    for line in open(COOKIE_FILE):
        if line.startswith('#') or not line.strip():
            continue
        parts = line.rstrip('\n').split('\t')
        if len(parts) >= 7 and parts[5] in USE:
            cookies[parts[5]] = parts[6].strip()
    return cookies


def save_cookies(cookies):
    lines = ['# Netscape HTTP Cookie File']
    for k, v in cookies.items():
        lines.append(f'.5ka.ru\tTRUE\t/\tTRUE\t2000000000\t{k}\t{v}')
    open(COOKIE_FILE, 'w').write('\n'.join(lines) + '\n')


COOKIES = load_cookies()


def request(path, params=None, retries=4):
    """GET относительно BASE с ротацией spsc (307). Возвращает (code, json|text, err)."""
    url = BASE + path
    if params:
        url += '?' + urllib.parse.urlencode(params)
    for attempt in range(retries):
        ch = '; '.join(f'{k}={v}' for k, v in COOKIES.items())
        r = subprocess.run(
            ['curl', '-sS', '-D', HDR_FILE, '-o', BODY_FILE, '-w', '%{http_code}', '-m', '25',
             '-A', UA, '-H', f'Referer: {REFERER}', '-H', f'Cookie: {ch}', url],
            capture_output=True, text=True)
        code = int(r.stdout.strip() or 0)
        body = open(BODY_FILE, encoding='utf-8', errors='replace').read()
        if code == 307:
            for line in open(HDR_FILE, encoding='utf-8', errors='replace'):
                if line.lower().startswith('set-cookie:') and 'spsc=' in line:
                    k, _, v = line.split(':', 1)[1].split(';')[0].strip().partition('=')
                    if v:
                        COOKIES[k] = v
                        save_cookies(COOKIES)
            continue
        if code == 403 and 'Проблемы со связью' in body:
            return code, None, 'WAF-403 (обновите cookies: node /home/longley/Projects/apk_test/sp_challenge2.js)'
        try:
            return code, json.loads(body), None
        except (ValueError, TypeError):
            return code, body, None
    return code, body, 'retries-exhausted (307-петля)'


# ---------- высокоуровневые методы сценария ----------
# Все возвращают (данные, ошибка). Ошибка — None при успехе, иначе строка/тело ответа.

def _ok(code, data, err):
    if code == 200 and err is None:
        return data, None
    return None, err or f'HTTP {code}: {str(data)[:200]}'


def find_closest(lat, lon):
    """Ближайший магазин по координатам -> (sap_code, err)."""
    code, data, err = request('shops/v1/shops/find-closest', {'lat': lat, 'lon': lon})
    if code == 200 and isinstance(data, dict):
        return data['sap_code'], None
    return None, err or f'HTTP {code}: {str(data)[:200]}'


def shop_card(sap_code):
    """Карточка магазина: адрес, часы, координаты."""
    code, data, err = request(f'shops/v1/shops/{urllib.parse.quote(sap_code, safe="")}')
    return _ok(code, data, err)


def store_discounts(sap_code, order_by='discount_desc'):
    """ВСЕ скидки магазина (плоский products[<=1000]). %2F-обход Referer-правила."""
    code, data, err = request('catalog%2Fv3%2Flisting',
                              {'store_id': sap_code, 'mode': 'store',
                               'type': 'discounts', 'order_by': order_by})
    if code == 200 and isinstance(data, dict):
        return data.get('products', []), None
    return None, err or f'HTTP {code}: {str(data)[:200]}'


def category_tree(sap_code):
    """Дерево категорий магазина: [{id, name, categories:[{id, name, ...}]}]."""
    code, data, err = request(f'catalog%2Fv3%2Fstores%2F{urllib.parse.quote(sap_code, safe="")}%2Fcategories',
                              {'mode': 'store'})
    if code == 200 and isinstance(data, list):
        return data, None
    return None, err or f'HTTP {code}: {str(data)[:200]}'


def category_discounts(sap_code, category_id, order_by='discount_desc'):
    """Скидки внутри категории."""
    code, data, err = request('catalog%2Fv3%2Flisting',
                              {'store_id': sap_code, 'mode': 'store', 'type': 'category',
                               'category_id': category_id, 'order_by': order_by})
    if code == 200 and isinstance(data, dict):
        return data.get('products', []), None
    return None, err or f'HTTP {code}: {str(data)[:200]}'


def price_info(product):
    """Типы скидки товара: (regular, discount, abs_diff, percent, cpd_promo_price, label)."""
    pr = product.get('prices') or {}
    reg = float(pr.get('regular') or 0)
    disc = float(pr['discount']) if pr.get('discount') else reg
    pct = round((reg - disc) / reg * 100, 1) if reg else 0
    cpd = float(pr['cpd_promo_price']) if pr.get('cpd_promo_price') else None
    label = (product.get('labels') or [{}])[0].get('label')
    return reg, disc, round(reg - disc, 2), pct, cpd, label


if __name__ == '__main__':
    import sys
    lat, lon = (float(sys.argv[1]), float(sys.argv[2])) if len(sys.argv) > 2 else (54.7388, 55.9721)
    sap, err = find_closest(lat, lon)
    print(f'Магазин: {sap} (ошибка: {err})')
    if not sap:
        sys.exit(1)
    card, err = shop_card(sap)
    if card:
        print(f'Адрес: {card.get("address")}, часы: {card.get("work_start_time")}-{card.get("work_end_time")}')
    prods, err = store_discounts(sap)
    print(f'Скидок магазина: {len(prods) if prods else 0} (ошибка: {err})')
    for p in (prods or [])[:5]:
        reg, disc, d, pct, cpd, label = price_info(p)
        extra = f', промо-цена {cpd}' if cpd else ''
        print(f'  {p["name"][:45]!r}: {reg} -> {disc} (-{d}, -{pct}%) [{label}]{extra}')
    tree, err = category_tree(sap)
    if tree:
        cats = [c for grp in tree for c in grp.get('categories', [])][:5]
        print(f'Категорий верхнего уровня: {len(tree)}; примеры: ' + ', '.join(c['name'] for c in cats))
        cid = cats[0]['id']
        cp, err = category_discounts(sap, cid)
        print(f'Скидки в "{cats[0]["name"]}": {len(cp) if cp else 0} (ошибка: {err})')
        for p in (cp or [])[:3]:
            reg, disc, d, pct, cpd, label = price_info(p)
            print(f'  {p["name"][:45]!r}: {reg} -> {disc} (-{d}, -{pct}%) [{label}]')