"""语言文件：中英文键一一对应、占位符一致、英文里没有中文、不含真实商标；生成器重跑不会把改好的措辞盖回去。"""
import json
import os
import re
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
LANG = os.path.normpath(os.path.join(HERE, "..", "common", "src", "main", "resources", "assets", "riffcraft", "lang"))
TRADEMARKS = r"\b(fender|gibson|ibanez|gretsch|rickenbacker|marshall|mesa|boogie|vox|orange amps?|tortex|dunlop|filter'?tron|tune-o-matic|tom-style|boss|mxr|electro-harmonix|big muff|tube screamer)\b"


def load(lang):
    with open(os.path.join(LANG, lang + ".json"), encoding="utf-8") as f:
        return json.load(f)


class LangTest(unittest.TestCase):
    def test_parity_and_placeholders(self):
        zh, en = load("zh_cn"), load("en_us")
        self.assertEqual(sorted(set(zh) - set(en)), [])
        self.assertEqual(sorted(set(en) - set(zh)), [])
        for k in zh:
            self.assertEqual(len(re.findall(r"%(\d+\$)?s|%%", zh[k])), len(re.findall(r"%(\d+\$)?s|%%", en[k])), k)

    def test_same_arguments_in_both_languages(self):
        # 中英文引用的是同一组参数（按位置）：只比个数会漏掉"中文用 %2$s、英文用 %3$s"这种一边读错参数的情况
        def used(v):
            out, n = set(), 0
            for m in re.finditer(r"%(?:(\d+)\$)?s", v):
                if m.group(1):
                    out.add(int(m.group(1)))
                else:
                    n += 1
                    out.add(n)
            return out
        zh, en = load("zh_cn"), load("en_us")
        for k in zh:
            if k in en:
                self.assertEqual(used(zh[k]), used(en[k]), (k, zh[k], en[k]))

    def test_english_is_english(self):
        for k, v in load("en_us").items():
            self.assertIsNone(re.search(r"[一-鿿]", v), (k, v))

    def test_no_real_trademarks(self):
        for lang in ("en_us", "zh_cn"):
            for k, v in load(lang).items():
                self.assertIsNone(re.search(TRADEMARKS, v, re.I), (lang, k, v))

    def test_generators_keep_polished_wording(self):
        before = load("en_us")
        import gen_display
        import gen_straps
        gen_display.main()
        gen_straps.main()
        self.assertEqual(before, load("en_us"))


if __name__ == "__main__":
    unittest.main()
