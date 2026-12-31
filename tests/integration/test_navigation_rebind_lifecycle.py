import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
MAIN_ACTIVITY = ROOT / "src/android/src/com/amoah/homehq/app/MainActivity.java"


def method_body(source, signature):
    match = re.search(signature, source)
    if match is None:
        raise AssertionError(f"Missing method: {signature}")
    start = source.index("{", match.start())
    depth = 0
    for index in range(start, len(source)):
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return source[start + 1:index]
    raise AssertionError(f"Unclosed method: {signature}")


class NavigationRebindLifecycleTest(unittest.TestCase):
    def test_destroy_does_not_cancel_accessibility_restore(self):
        source = MAIN_ACTIVITY.read_text()

        on_destroy = method_body(source, r"protected void onDestroy\(\)")
        check_binding = method_body(source, r"private void checkNavigationBinding\(\)")

        self.assertIn("removeCallbacks(checkNavigationBinding)", on_destroy)
        self.assertNotIn("removeCallbacks(completeNavigationRebind)", on_destroy)
        self.assertLess(check_binding.index("setNavigationServices(withoutNavigation(services))"),
                        check_binding.index("postDelayed(completeNavigationRebind"))


if __name__ == "__main__":
    unittest.main()
