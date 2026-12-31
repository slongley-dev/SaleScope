#!/usr/bin/env python3
"""Проверка локального провайдера: выбор магазина, скидки, категории, карточка товара.

Работает БЕЗ cookies/Referer/307 — ровно так, как будет ходить боевой код.
Перед запуском должен работать server.py на той же схеме/хосте/порту.

Запуск:  python3 test_provider.py [lat] [lon] [base_url]
По умолчанию: Уфа (54.7388, 55.9721), http://127.0.0.1:8787
"""
import sys

import requests

lat, lon = (float(sys.argv[1]), float(sys.argv[2])) if len(sys.argv) > 2 else (54.7388, 55.9721)
BASE = sys.argv[3] if len(sys.argv) > 3 else 'http://127.0.0.1:8787'
API = BASE.rstrip('/') + '/api/'

s = requests.Session()  # ни cookies, ни UA, ни Referer — всё делает провайдер
fails = 0


def check(name, ok, detail=''):
    global fails
    print(f'{"✅" if ok else "❌"} {name}' + (f' — {detail}' if detail else ''))
    if not ok:
        fails += 1


# 1. Выбор магазина
r = s.get(API + 'shops/v1/shops/find-closest', params={'lat': lat, 'lon': lon}, timeout=30)
check('find-closest', r.status_code == 200, f'HTTP {r.status_code}')
sap = r.json().get('sap_code')
check('sap_code получен', bool(sap), str(sap))

# 2. Карточка магазина
r = s.get(API + f'shops/v1/shops/{sap}', timeout=30)
card = r.json() if r.status_code == 200 else {}
check('карточка магазина', r.status_code == 200 and bool(card.get('address')),
      card.get('address', f'HTTP {r.status_code}'))

# 3. Скидки магазина (сортировка по % скидки)
r = s.get(API + 'catalog/v3/listing',
          params={'store_id': sap, 'mode': 'store', 'type': 'discounts',
                  'order_by': 'discount_desc'}, timeout=30)
prods = r.json().get('products', []) if r.status_code == 200 else []
check('скидки магазина', r.status_code == 200 and len(prods) > 0,
      f'{len(prods)} товаров')
for p in prods[:3]:
    pr = p.get('prices') or {}
    print(f'    {p.get("name", "?")[:40]!r}: {pr.get("regular")} -> {pr.get("discount")}')

# 4. Дерево категорий
r = s.get(API + f'catalog/v3/stores/{sap}/categories', params={'mode': 'store'}, timeout=30)
tree = r.json() if r.status_code == 200 else []
cats = [c for g in tree for c in (g.get('categories') or [])] if isinstance(tree, list) else []
check('дерево категорий', r.status_code == 200 and cats, f'{len(cats)} категорий')

# 5. Скидки внутри первой категории
if cats:
    r = s.get(API + 'catalog/v3/listing',
              params={'store_id': sap, 'mode': 'store', 'type': 'category',
                      'category_id': cats[0]['id'], 'order_by': 'discount_desc'}, timeout=30)
    cp = r.json().get('products', []) if r.status_code == 200 else []
    check(f'скидки категории «{cats[0]["name"]}»', r.status_code == 200 and len(cp) > 0,
          f'{len(cp)} товаров')

    # 6. Карточка товара (состав, фото) из первой скидки
    plu = (cp or prods or [{}])[0].get('plu')
    if plu:
        r = s.get(API + f'catalog/v2/stores/{sap}/products/{plu}', params={'mode': 'store'},
                  timeout=30)
        d = r.json() if r.status_code == 200 else {}
        check('карточка товара', r.status_code == 200 and bool(d.get('image_links')),
              f'plu={plu}, есть фото: {bool(d.get("image_links"))}, '
              f'состав: {bool(d.get("ingredients"))}')

# 7. Кэш: повторный запрос должен отдаваться с X-Provider: cached
r = s.get(API + f'catalog/v3/stores/{sap}/categories', params={'mode': 'store'}, timeout=30)
check('кэш провайдера', r.headers.get('X-Provider') == 'cached',
      f'X-Provider={r.headers.get("X-Provider")}')

print(('\nВСЕ ПРОВЕРКИ ПРОЙДЕНЫ' if fails == 0 else f'\nПРОВАЛЕНО ПРОВЕРОК: {fails}'))
sys.exit(1 if fails else 0)