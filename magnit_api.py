#!/usr/bin/env python3
"""Read the Magnit mobile catalog API and optionally export a full search."""

import argparse
import csv
import json
import re
import sys
from http.client import IncompleteRead
from pathlib import Path
from tempfile import TemporaryDirectory
from time import monotonic, sleep
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, Request, build_opener


BASE_URL = "https://middle-api.magnit.ru"
APP_VERSION = "8.135.0"
SEARCH_PATH = "/v2/goods/search"
MAX_PAGE_SIZE = 50
REQUEST_INTERVAL = 1.0


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def request(path, *, query=None, body=None, promotions=False):
    headers = {"Accept": "application/json"}
    if promotions:
        headers["X-App-Version"] = APP_VERSION
    data = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
    url = BASE_URL + path
    if query:
        url += "?" + urlencode(query)
    req = Request(url, data=data, headers=headers)
    with build_opener(NoRedirect()).open(req, timeout=15) as response:
        return json.load(response)


def integer_at_least(minimum):
    def parse(value):
        number = int(value)
        if number < minimum:
            raise argparse.ArgumentTypeError(f"expected an integer >= {minimum}")
        return number
    return parse


def arguments(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    commands = cli.add_subparsers(dest="command", required=True)

    cities = commands.add_parser("cities", help="find city FIAS IDs")
    cities.add_argument("query")
    cities.add_argument("--type", choices=("magnit", "market", "pharmacy"), default="magnit")
    cities.add_argument("--page", type=integer_at_least(1), default=1)
    cities.add_argument("--size", type=integer_at_least(1), default=5)

    for name in ("default-store", "stores"):
        command = commands.add_parser(name)
        command.add_argument("city_id")
        if name == "stores":
            command.add_argument("query", nargs="?")
            command.add_argument("--magnit-details", action="store_true",
                                 help="resolve addresses of OWNER_MAGNIT results")

    categories = commands.add_parser("categories", help="get the product category tree")
    categories.add_argument("store_code")
    categories.add_argument("--depth", type=integer_at_least(1), default=2)
    categories.add_argument("--store-type", default="1")
    categories.add_argument("--catalog-type", default="1")

    for name in ("search", "filters"):
        command = commands.add_parser(name)
        command.add_argument("--store-code", required=True)
        command.add_argument("--store-type", default="1", help="catalog API code, 1 for MM")
        command.add_argument("--catalog-type", default="1", help="1 for in-store catalog")
        command.add_argument("--term", help="omitting this option leaves term out of the JSON")
        command.add_argument("--discount", action="store_true")
        command.add_argument("--category-id", type=integer_at_least(1), action="append", default=[])
        if name == "search":
            command.add_argument("--city-id")
            command.add_argument("--limit", type=integer_at_least(1))
            command.add_argument("--offset", type=integer_at_least(0), default=0)
            command.add_argument("--sort", choices=("relevance", "price", "discount", "popularity"),
                                 default="relevance")
            command.add_argument("--order", choices=("asc", "desc"), default="desc")
            command.add_argument("--all", action="store_true", help="follow nextOffset to the end")
            command.add_argument("--output", type=Path, help="new directory for catalog.json and catalog.csv")

    for name in ("promotions", "promotion-categories", "promotion-item"):
        command = commands.add_parser(name)
        command.add_argument("store_code")
        if name == "promotions":
            command.add_argument("--offset", type=integer_at_least(0), default=0)
            command.add_argument("--category-id")
        if name == "promotion-item":
            command.add_argument("product_code")

    args = cli.parse_args(argv)
    if args.command == "search":
        if args.limit is None:
            args.limit = MAX_PAGE_SIZE if args.all else 5
        if args.output is not None and (not args.all or args.offset != 0):
            cli.error("--output requires --all and offset 0")
        if args.all and args.limit > MAX_PAGE_SIZE:
            cli.error(f"--all requires --limit <= {MAX_PAGE_SIZE}")
    if args.command == "categories" and not re.fullmatch(r"[a-zA-Z0-9_-]+", args.store_code):
        cli.error("invalid store code")
    return args


def run(args):
    match args.command:
        case "cities":
            return request("/v1/cities/search", query={
                "query": args.query, "type": args.type, "page": args.page, "size": args.size,
            })
        case "default-store":
            return request("/v1/stores-facade/stores/default", query={"cityFiasId": args.city_id})
        case "stores":
            filters = {"cityFiasId": args.city_id}
            if args.query is not None:
                filters["query"] = args.query
            result = request("/v1/stores-facade/search", body={"filters": filters})
            if not args.magnit_details:
                return result
            external_ids = [
                row["externalId"] for row in result["items"]["items"]
                if row["externalId"]["owner"] == "OWNER_MAGNIT"
            ]
            if not external_ids:
                return {"stores": []}
            sleep(REQUEST_INTERVAL)
            result = request("/v1/stores-facade/stores", body={"externalIds": external_ids})
            return {"stores": [row for row in result["stores"] if row.get("cityFiasId") == args.city_id]}
        case "categories":
            return request(f"/v3/categories/store/{args.store_code}", query={
                "catalogtype": args.catalog_type, "storetype": args.store_type, "depth": args.depth,
            })
        case "promotions":
            query = {"storeCode": args.store_code, "limit": 10, "offset": args.offset, "adult": "false"}
            if args.category_id is not None:
                query["categoryId"] = args.category_id
            return request("/v1/promotions", query=query, promotions=True)
        case "promotion-categories":
            return request("/v1/promotions/categories", query={"storeCode": args.store_code},
                           promotions=True)
        case "promotion-item":
            return request("/v1/promotions/item", query={
                "shopCode": args.store_code, "productCode": args.product_code,
            }, promotions=True)

    body = {
        "catalogType": args.catalog_type,
        "storeType": args.store_type,
        "includeAdultGoods": False,
    }
    if args.term is not None:
        body["term"] = args.term
    if args.command == "filters":
        body.update(categoryIDs=args.category_id, storeCodes=[args.store_code], onlyDiscount=args.discount)
        return request("/v1/goods/filters", body=body)

    body.update(storeCode=args.store_code, pagination={"limit": args.limit, "offset": args.offset},
                sort={"type": args.sort, "order": args.order})
    if args.category_id:
        body["categories"] = args.category_id
    if args.city_id is not None:
        body["cityId"] = args.city_id
    if args.discount:
        body["filters"] = [{"id": "onlyDiscount", "type": "checkBox", "value": "true"}]
    return search_all(body) if args.all else request(SEARCH_PATH, body=body)


def search_all(body):
    items = {}
    totals = set()
    pages = raw_count = 0
    offset = start = body["pagination"]["offset"]
    limit = body["pagination"]["limit"]
    next_request = monotonic()

    while True:
        payload = body | {"pagination": {"limit": limit, "offset": offset}}
        for attempt in range(3):
            sleep(max(0, next_request - monotonic()))
            next_request = monotonic() + REQUEST_INTERVAL
            try:
                page = request(SEARCH_PATH, body=payload)
                break
            except HTTPError as error:
                if (error.code not in (500, 502, 503, 504)
                        or error.headers.get("Retry-After") or attempt == 2):
                    raise
                error.close()
            except (URLError, TimeoutError, IncompleteRead, ConnectionError):
                if attempt == 2:
                    raise
            next_request = max(next_request, monotonic() + 2 ** (attempt + 1))

        pagination = page["pagination"]
        rows = page["items"]
        total = pagination["totalCount"]
        has_more = pagination["hasMore"]
        if (pagination["offset"] != offset or type(total) is not int or total < 0
                or type(has_more) is not bool or not isinstance(rows, list) or len(rows) > limit):
            raise ValueError(f"unexpected pagination response at offset {offset}")

        pages += 1
        raw_count += len(rows)
        totals.add(total)
        for row in rows:
            key = row["id"]
            if not isinstance(key, str) or not key or row.get("storeCode") != body["storeCode"]:
                raise ValueError(f"unexpected item identity at offset {offset}")
            items.setdefault(key, row)

        if not has_more:
            if pagination.get("nextOffset") is not None:
                raise ValueError(f"unexpected nextOffset on last page at offset {offset}")
            break
        next_offset = pagination.get("nextOffset")
        if not rows or type(next_offset) is not int or next_offset != offset + len(rows):
            raise ValueError(f"invalid nextOffset at offset {offset}")
        offset = next_offset

    return {
        "request": body,
        "pagination": {
            "pages": pages, "lastOffset": offset, "reportedTotals": sorted(totals),
            "rawCount": raw_count, "uniqueCount": len(items), "duplicates": raw_count - len(items),
            "complete": start == 0 and totals == {len(items)},
        },
        "items": list(items.values()),
    }


def export_catalog(result, output):
    if output.exists():
        raise FileExistsError(f"output already exists: {output}")
    with TemporaryDirectory(dir=output.parent) as temp:
        staging = Path(temp) / "catalog"
        staging.mkdir()
        (staging / "catalog.json").write_text(
            json.dumps(result, indent=2, ensure_ascii=False) + "\n", encoding="utf-8",
        )
        with (staging / "catalog.csv").open("w", encoding="utf-8-sig", newline="") as file:
            csv_rows = csv.writer(file)
            csv_rows.writerow(("storeCode", "id", "productId", "name", "priceKopecks",
                               "oldPriceKopecks", "discountPercent", "quantity", "isPromotion",
                               "promotionEndDate", "badges", "imageUrl"))
            for row in result["items"]:
                promo = row.get("promotion") or {}
                image = next((media.get("url") for media in (row.get("gallery") or [])
                              if media.get("type") == "IMAGE" and media.get("url")), None)
                badges = [badge.get("text") for badge in (row.get("badges") or [])]
                csv_rows.writerow((
                    row["storeCode"], row["id"], row.get("productId"), row.get("name"),
                    row.get("price"), promo.get("oldPrice"), promo.get("discountPercent"),
                    row.get("quantity"), promo.get("isPromotion"), promo.get("endDate"),
                    json.dumps(badges, ensure_ascii=False), image,
                ))
        staging.rename(output)


def main():
    try:
        args = arguments()
        if args.command == "search" and args.output is not None:
            if args.output.exists() or not args.output.parent.is_dir():
                raise ValueError("--output must be a new directory within an existing parent")
        result = run(args)
        if args.command == "search" and args.all:
            summary = result["pagination"]
            if args.offset == 0 and not summary["complete"]:
                print(f"Catalog is incomplete: {json.dumps(summary)}", file=sys.stderr)
                return 1
            if args.output is not None:
                export_catalog(result, args.output)
                result = summary | {"output": str(args.output)}
    except HTTPError as error:
        with error:
            body = error.read(8192).decode("utf-8", errors="replace")
        print(f"HTTP {error.code} {error.reason}\n{body}", file=sys.stderr)
        return 1
    except (OSError, IncompleteRead, KeyError, TypeError, ValueError) as error:
        print(f"Request failed: {error}", file=sys.stderr)
        return 1
    print(json.dumps(result, indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
