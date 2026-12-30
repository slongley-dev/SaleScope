import unittest
from email.message import Message
from urllib.error import HTTPError, URLError
from unittest.mock import patch

import magnit_api as api


def page(ids, offset, next_offset, total):
    return {
        "items": [{"storeCode": "001", "id": item_id} for item_id in ids],
        "pagination": {"offset": offset, "nextOffset": next_offset, "totalCount": total,
                       "hasMore": next_offset is not None},
    }


class PaginationTest(unittest.TestCase):
    def setUp(self):
        requests = patch.object(api, "request")
        delay = patch.object(api, "sleep")
        self.request = requests.start()
        self.delay = delay.start()
        self.addCleanup(requests.stop)
        self.addCleanup(delay.stop)
        self.body = {"storeCode": "001", "pagination": {"limit": 2, "offset": 0}}

    def test_retry_and_deduplicate(self):
        self.request.side_effect = [
            URLError("temporary"), page(["a", "b"], 0, 2, 3), page(["b", "c"], 2, None, 3),
        ]
        result = api.search_all(self.body)
        self.assertEqual([row["id"] for row in result["items"]], ["a", "b", "c"])
        self.assertEqual(result["pagination"]["duplicates"], 1)
        self.assertTrue(result["pagination"]["complete"])
        self.assertEqual([call.kwargs["body"]["pagination"]["offset"]
                          for call in self.request.call_args_list], [0, 0, 2])
        self.assertGreater(self.delay.call_args_list[1].args[0], 1)

    def test_stop_on_rate_limit(self):
        self.request.side_effect = HTTPError(api.BASE_URL, 429, "rate limited", Message(), None)
        with self.assertRaises(HTTPError):
            api.search_all(self.body)
        self.request.assert_called_once()

    def test_reject_stalled_offset(self):
        self.request.return_value = page(["a"], 0, 0, 2)
        with self.assertRaisesRegex(ValueError, "invalid nextOffset"):
            api.search_all(self.body)

    def test_mark_count_mismatch_as_incomplete(self):
        self.request.return_value = page(["a"], 0, None, 2)
        self.assertFalse(api.search_all(self.body)["pagination"]["complete"])
