#!/usr/bin/env python3
"""Демонстрация для гайда: сценарий «магазин → все скидки → категория → скидки категории» на requests."""
import requests

BASE = 'https://5d.5ka.ru/api/'
UA = ('Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 '
      '(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36')

s = requests.Session()
s.headers.update({'User-Agent': UA, 'Referer': 'https://5ka.ru/'})
# Cookies ServicePipe: spid, spsc, spjser (если есть spjs — убрать!)
s.cookies.update({
    'spid': '<spid>',
    'spsc': '<spsc>',
    'spjser': '<spjser>',
})


def get(path, params=None):
    r = s.get(BASE + path, params=params, allow_redirects=False)
    if r.status_code == 307:  # ротация cookie spsc — обновляем и повторяем
        r = s.get(BASE + path, params=params)
    r.raise_for_status()
    return r.json()


# Шаг 1. Магазин по координатам (координаты — из любого геокодера)
sap = get('shops/v1/shops/find-closest', {'lat': 54.7388, 'lon': 55.9721})['sap_code']
print('Магазин:', sap)

card = get(f'shops/v1/shops/{sap}')
print(f"Адрес: {card['address']}, часы: {card['work_start_time']}–{card['work_end_time']}")

# Шаг 2. Все скидки магазина (сортировка по проценту скидки)
discounts = get('catalog%2Fv3%2Flisting',
                {'store_id': sap, 'mode': 'store', 'type': 'discounts',
                 'order_by': 'discount_desc'})['products']
print('Скидок:', len(discounts))
for p in discounts[:3]:
    pr = p['prices']
    print(f"  {p['name'][:40]!r}: {pr['regular']} -> {pr['discount']}")

# Шаг 3. Дерево категорий
tree = get(f'catalog%2Fv3%2Fstores%2F{sap}%2Fcategories', {'mode': 'store'})
cats = [c for group in tree for c in group.get('categories', [])]
print('Категорий:', len(cats), '| первая:', cats[0]['name'])

# Шаг 4. Скидки в категории
in_cat = get('catalog%2Fv3%2Flisting',
             {'store_id': sap, 'mode': 'store', 'type': 'category',
              'category_id': cats[0]['id'], 'order_by': 'discount_desc'})['products']
print(f"Скидок в «{cats[0]['name']}»:", len(in_cat))