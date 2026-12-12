"""Telaio's rules, with no network: python3 -m unittest discover -s .github/telaio"""
import unittest

from telaio import App, Lift, builds_apps, next_step, plan, stand_of

MAIN = "f" * 40
OLD = "a" * 40
GREEN = [("Build APK", "completed", "success"), ("Shapes test", "completed", "success")]
RED = [("Build APK", "completed", "failure")]
RUNNING = [("Build APK", "in_progress", None)]


def app(repo, stand="behind", lifts=()):
    return App(repo, OLD if stand != "current" else MAIN, stand, 2 if stand == "behind" else 0, list(lifts))


def acts(p, kind):
    return [a for a in p["actions"] if a[0] == kind]


class Paths(unittest.TestCase):
    def test_only_kit_code_builds_apps(self):
        self.assertTrue(builds_apps("kit/src/main/java/com/cerniera/kit/Controls.kt"))
        self.assertTrue(builds_apps("kit/build.gradle.kts"))
        for p in ("CLAUDE.md", "README.md", "kit/NOTES.md", ".github/workflows/telaio.yml",
                  "banco/src/x.kt", "lab/build.gradle.kts", "settings.gradle.kts"):
            self.assertFalse(builds_apps(p), p)


class Stands(unittest.TestCase):
    def test_text_only_change_counts_as_current(self):
        self.assertEqual(stand_of(OLD, MAIN, {"ahead_by": 2, "behind_by": 0, "files": [{"filename": "CLAUDE.md"}]}), ("quiet", 2))

    def test_code_change_is_behind(self):
        cmp = {"ahead_by": 3, "behind_by": 0, "files": [{"filename": "CLAUDE.md"}, {"filename": "kit/src/Kit.kt"}]}
        self.assertEqual(stand_of(OLD, MAIN, cmp), ("behind", 3))

    def test_kit_branch_pin_is_never_moved(self):
        self.assertEqual(stand_of(OLD, MAIN, {"ahead_by": 3, "behind_by": 1, "files": []})[0], "kitbranch")

    def test_unknown_and_current(self):
        self.assertEqual(stand_of(OLD, MAIN, None)[0], "unknown")
        self.assertEqual(stand_of(MAIN, MAIN, None)[0], "current")

    def test_300_files_taken_as_code(self):
        cmp = {"ahead_by": 9, "behind_by": 0, "files": [{"filename": f"d{i}.md"} for i in range(300)]}
        self.assertEqual(stand_of(OLD, MAIN, cmp)[0], "behind")


class Steps(unittest.TestCase):
    def test_next(self):
        self.assertEqual(next_step(GREEN), "MERGE")
        self.assertEqual(next_step(RED), "FAILED")
        self.assertEqual(next_step(RUNNING), "WAIT")
        self.assertEqual(next_step([]), "WAIT")
        self.assertEqual(next_step([("Shapes test", "completed", "success")]), "WAIT")


class Canary(unittest.TestCase):
    def test_collaudo_goes_first(self):
        p = plan([app("Collaudo"), app("Solco"), app("Cielo")], MAIN, None, False)
        self.assertEqual(p["stage"], "testing")
        self.assertEqual(acts(p, "lift"), [("lift", "Collaudo")])
        self.assertEqual(p["apps"]["Solco"]["state"], "waiting")

    def test_rest_wait_a_day(self):
        p = plan([app("Collaudo", "current"), app("Solco")], MAIN, 5.0, False)
        self.assertEqual(p["stage"], "waiting")
        self.assertEqual(acts(p, "lift"), [])

    def test_rest_follow_after_a_day(self):
        p = plan([app("Collaudo", "current"), app("Solco"), app("Cielo")], MAIN, 24.5, False)
        self.assertEqual(p["stage"], "released")
        self.assertEqual(sorted(acts(p, "lift")), [("lift", "Cielo"), ("lift", "Solco")])

    def test_release_skips_the_wait(self):
        p = plan([app("Collaudo", "quiet"), app("Solco")], MAIN, 1.0, True)
        self.assertEqual(acts(p, "lift"), [("lift", "Solco")])

    def test_release_never_skips_collaudo(self):
        p = plan([app("Collaudo"), app("Solco")], MAIN, None, True)
        self.assertEqual(acts(p, "lift"), [("lift", "Collaudo")])

    def test_red_collaudo_holds_everyone(self):
        red = Lift("telaio-kit-fffffff", "1" * 40, MAIN, 30, RED)
        p = plan([app("Collaudo", lifts=[red]), app("Solco")], MAIN, None, True)
        self.assertEqual(p["stage"], "held")
        self.assertEqual(acts(p, "lift"), [])
        self.assertEqual(p["apps"]["Collaudo"]["state"], "red")

    def test_no_lift_while_one_is_running(self):
        running = Lift("telaio-kit-fffffff", "1" * 40, MAIN, 10, RUNNING)
        p = plan([app("Collaudo", lifts=[running])], MAIN, None, False)
        self.assertEqual(acts(p, "lift"), [])
        self.assertEqual(p["apps"]["Collaudo"]["state"], "lifting")


class Landing(unittest.TestCase):
    def test_green_lift_merges_whatever_the_stage(self):
        green = Lift("telaio-kit-aaaaaaa", "2" * 40, OLD, 60, GREEN)
        p = plan([app("Collaudo"), app("Solco", lifts=[green])], MAIN, None, False)
        self.assertIn(("merge", "Solco", "telaio-kit-aaaaaaa", OLD), p["actions"])

    def test_build_started_by_hand_when_none_ran(self):
        quiet = Lift("telaio-kit-fffffff", "3" * 40, MAIN, 30, [])
        p = plan([app("Collaudo", "current"), app("Solco", lifts=[quiet])], MAIN, 30, False)
        self.assertIn(("dispatch", "Solco", "telaio-kit-fffffff"), p["actions"])
        self.assertEqual(acts(p, "lift"), [])

    def test_open_lift_for_older_kit_is_waited_for(self):
        # Solco on 12 Dec: yesterday's bring-up to f442862 never got a run; Kit main has moved on
        stale = Lift("telaio-kit-aaaaaaa", "3" * 40, OLD, 1773, [])
        p = plan([app("Collaudo", "quiet"), app("Solco", lifts=[stale])], MAIN, 29.5, False)
        self.assertEqual(p["actions"], [("dispatch", "Solco", "telaio-kit-aaaaaaa")])
        self.assertEqual(p["apps"]["Solco"]["state"], "lifting")

    def test_red_lift_for_older_kit_doesnt_block_a_new_one(self):
        red = Lift("telaio-kit-aaaaaaa", "3" * 40, OLD, 900, RED)
        p = plan([app("Collaudo", "quiet"), app("Solco", lifts=[red])], MAIN, 30, False)
        self.assertIn(("lift", "Solco"), p["actions"])

    def test_no_dispatch_in_the_first_minutes(self):
        fresh = Lift("telaio-kit-fffffff", "3" * 40, MAIN, 1, [])
        p = plan([app("Solco", lifts=[fresh])], MAIN, None, False)
        self.assertEqual(acts(p, "dispatch"), [])

    def test_older_red_branch_tidied_when_newer_lands(self):
        old = Lift("telaio-kit-aaaaaaa", "4" * 40, OLD, 900, RED)
        new = Lift("telaio-kit-fffffff", "5" * 40, MAIN, 30, GREEN)
        p = plan([app("Collaudo", "current"), app("Solco", lifts=[old, new])], MAIN, 30, False)
        self.assertIn(("tidy", "Solco", "telaio-kit-aaaaaaa"), p["actions"])

    def test_kit_branch_and_current_left_alone(self):
        p = plan([app("Collaudo", "current"), app("Nodo", "kitbranch"), app("Cielo", "quiet")], MAIN, 30, False)
        self.assertEqual(acts(p, "lift"), [])
        self.assertEqual(p["apps"]["Cielo"]["state"], "current")
        self.assertEqual(p["apps"]["Nodo"]["state"], "kitbranch")


if __name__ == "__main__":
    unittest.main()
