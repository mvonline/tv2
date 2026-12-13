import unittest

from ai_categorize import categorize_channel


class TopicTests(unittest.TestCase):
    def test_irib_topics(self):
        for slug, expected in {
            "irib-pooya": "kids", "irib-varzesh-live-tv": "sport",
            "irib-mostanad": "documentary", "irib1-live": "national",
            "shabakeh-khabar-live": "news", "irib-quran": "religious",
        }.items():
            with self.subTest(slug=slug):
                self.assertEqual(categorize_channel({"slug": slug, "category_path": "/irib-live-tv"}), expected)

    def test_regional_and_radio(self):
        self.assertEqual(categorize_channel({"category_path": "/irib-ostani-live-tv"}), "regional")
        self.assertEqual(categorize_channel({"media_type": "radio", "slug": "radionama-varzesh"}), "radio")

    def test_language_prefix(self):
        self.assertEqual(categorize_channel({"page_url": "https://example.org/farsi-film-tv/classic"}), "movie")
