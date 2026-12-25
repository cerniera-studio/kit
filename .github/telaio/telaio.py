#!/usr/bin/env python3
"""
Telaio, automatic (12 Dec 2026): every app follows Kit main without a tap.

Each run (on a push to Kit main, every 15 minutes, or from Officina's Release):

1. Reads Kit main and every studio app that pins the Kit (`kit` submodule on its main).
2. Works out where each app stands. A pin with only text changes behind it (nothing under kit/kit,
   the only folder apps build) counts as current: rebuilding 13 apps for a CLAUDE.md line changes
   nothing in any of them. A pin holding Kit commits that aren't on Kit main is never moved.
3. Collaudo goes first. The rest only ever get a Kit that Collaudo's main already has. Each app's day of
   waiting starts when Collaudo first landed something that app hasn't got, and a newer Kit change never
   starts it again (25 Dec 2026: on a busy day every change reset one shared clock, so nothing moved and
   Fold Taskbar fell 35 commits behind). Release in Officina skips the wait.
4. A bring-up is the same as Telaio's tap: a branch `telaio-kit-<sha>` from the app's main whose only
   commit moves the `kit` gitlink; the app's CI runs there (started by hand when its build only runs on
   main); once every run is green it is merged into main and the branch removed. A red run, or a merge
   conflict, leaves it on the branch and main untouched.
5. Writes where everything stands to telaio.json on Kit's `telaio-state` branch, which Officina reads.

6. While a bring-up is being checked, the run stays and looks again every few minutes, so it lands when
   it goes green. GitHub starts a "every 15 minutes" schedule only every few hours (25 Dec 2026).

7. A check that fails is run once more before it counts as red: Collaudo's emulator walks sometimes fail
   on good code (13, 23 and 25 Dec 2026), and a red Collaudo holds every other app back.

Pause is GitHub's own: Officina disables this workflow, and nothing runs until it is enabled again.

The rules (plan) are plain functions with no network, tested in test_telaio.py.
"""
from __future__ import annotations

import base64
import json
import os
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field
from datetime import datetime, timezone

ORG = "cerniera-studio"
KIT = "kit"
CANARY = "Collaudo"
PREFIX = "telaio-kit-"
WAIT_HOURS = 24
# A bring-up branch with no run on it after this long gets its build started by hand
DISPATCH_AFTER_MIN = 4
# How long one run stays with the bring-ups under way, and how often it looks
STAY_MIN = 75
LOOK_EVERY_MIN = 5
STATE_BRANCH = "telaio-state"
STATE_FILE = "telaio.json"

# ---- The rules ----------------------------------------------------------------------------------


def builds_apps(path: str) -> bool:
    """Apps take the Kit as kit/kit (settings: project(":kit").projectDir = file("kit/kit")).
    Nothing outside it, and no Markdown inside it, reaches an app's build."""
    return path.startswith("kit/") and not path.lower().endswith(".md")


@dataclass
class Lift:
    branch: str
    sha: str
    kit: str  # the Kit commit its head pins
    age_min: float
    runs: list  # [(workflow name, status, conclusion)]
    again: list = field(default_factory=list)  # ids of failed runs on their first attempt


@dataclass
class App:
    repo: str
    pin: str | None
    # current | quiet | behind | kitbranch | unknown
    stand: str
    behind: int = 0
    lifts: list = field(default_factory=list)
    # Hours since Collaudo's main first held something this app hasn't got; None when it has all of it
    owed_h: float | None = None


def next_step(runs) -> str:
    """WAIT, MERGE or FAILED, exactly as Officina's Telaio.next."""
    if any(s == "completed" and c not in ("success", "skipped", "neutral") for _, s, c in runs):
        return "FAILED"
    if not any(n == "Build APK" for n, _, _ in runs):
        return "WAIT"
    if any(s != "completed" for _, s, _ in runs):
        return "WAIT"
    return "MERGE"


def owed_since(landings: list[float], moved: float | None) -> float | None:
    """
    When an app's day began: the first time Collaudo's main moved its Kit after this app last moved its
    own. Later Collaudo landings don't change the answer. landings: epoch seconds, any order.
    """
    if not landings:
        return None
    later = [t for t in landings if moved is None or t > moved]
    return min(later) if later else max(landings)


def plan(apps: list[App], kit_main: str, tried: str | None, release: bool) -> dict:
    """
    What to do this run, and where everything stands.
    tried: the Kit commit on Collaudo's main, the newest one the rest may have.
    Returns {"actions": [...], "stage": ..., "apps": {repo: {...}}}.
    Actions: ("lift", repo, kit), ("dispatch", repo, branch), ("merge", repo, branch, kit), ("tidy", repo, branch).
    """
    actions: list[tuple] = []
    status: dict[str, dict] = {}
    by = {a.repo: a for a in apps}
    canary = by.get(CANARY)

    def target(a: App) -> str:
        """The Kit an app is brought up to: Kit main for Collaudo, Collaudo's own for the rest."""
        return kit_main if a.repo == CANARY or canary is None or not tried else tried

    def step_of(a: App, l: Lift) -> str:
        """next_step, but a first failure on a Kit that is still wanted is RETRY (or WAIT while others run)."""
        step = next_step(l.runs)
        if step != "FAILED" or not l.again or a.stand != "behind" or l.kit not in (kit_main, target(a)):
            return step
        return "RETRY" if all(s == "completed" for _, s, _ in l.runs) else "WAIT"

    # Bring-ups already under way land whatever the stage: they were started for a reason.
    # The one that speaks for an app: any still in flight (whatever Kit it pins: it lands first, and a
    # next one follows only if the app is still behind), else a red one for the Kit it is due. A red one
    # for an older Kit doesn't stop a new bring-up: the newer Kit may be the fix.
    open_for: dict[str, Lift] = {}
    for a in apps:
        for l in a.lifts:
            step = step_of(a, l)
            if step == "MERGE":
                actions.append(("merge", a.repo, l.branch, l.kit))
            elif step == "RETRY":
                actions.append(("retry", a.repo, l.branch, tuple(l.again)))
            elif step == "WAIT" and not l.runs and l.age_min >= DISPATCH_AFTER_MIN:
                actions.append(("dispatch", a.repo, l.branch))
        live = [l for l in a.lifts if step_of(a, l) != "FAILED"]
        red = [l for l in a.lifts if step_of(a, l) == "FAILED" and l.kit in (kit_main, target(a))]
        if live or red:
            open_for[a.repo] = max(live, key=lambda l: -l.age_min) if live else red[0]

    def lifting(a: App) -> dict | None:
        """Where an app's newest bring-up stands, if it has one that counts."""
        l = open_for.get(a.repo)
        if l is None:
            return None
        step = step_of(a, l)
        if step == "RETRY":
            return {"state": "lifting", "branch": l.branch, "words": f"A check failed on {l.branch}: trying it once more"}
        if step == "FAILED":
            return {"state": "red", "branch": l.branch, "words": f"A run failed on {l.branch}, so the Kit change is left there. Main is unchanged."}
        if step == "MERGE":
            return {"state": "landing", "branch": l.branch, "words": f"Green on {l.branch}: merging into main"}
        if not l.runs:
            return {"state": "lifting", "branch": l.branch, "words": f"Waiting for its build to start on {l.branch}"}
        return {"state": "lifting", "branch": l.branch, "words": f"Checks running on {l.branch}"}

    # Collaudo first
    if canary is None:
        stage = "nocanary"
    elif canary.stand == "behind":
        stage = "testing"
    elif canary.stand in ("current", "quiet"):
        stage = "waiting" if any(a.repo != CANARY and a.stand == "behind" and a.repo not in open_for and a.owed_h is not None
                                 and a.owed_h < WAIT_HOURS and not release for a in apps) else "released"
    else:
        stage = "held"

    # A red Collaudo holds everyone back
    canary_lift = lifting(canary) if canary else None
    if canary_lift and canary_lift["state"] == "red":
        stage = "held"

    for a in apps:
        s = {"pin": a.pin, "stand": a.stand, "behind": a.behind}
        live = lifting(a)
        if a.stand in ("current", "quiet"):
            s.update(state="current", words="On Kit main" if a.stand == "current" else "Kit main's app code: only text changes since its pin")
        elif a.stand == "kitbranch":
            s.update(state="kitbranch", words="Pinned to a Kit commit not on Kit main; merge that Kit change into Kit main first")
        elif a.stand == "unknown":
            s.update(state="unknown", words="Its pin isn't a commit the Kit has; pin it again by hand")
        elif live:
            s.update(live)
        else:
            if a.owed_h is not None and a.repo != CANARY:
                s["owedH"] = a.owed_h
            if a.repo == CANARY or canary is None:
                go = True
            else:
                go = stage != "held" and a.owed_h is not None and (release or a.owed_h >= WAIT_HOURS)
            if go:
                actions.append(("lift", a.repo, target(a)))
                s.update(state="lifting", words="Being brought up")
            elif stage == "held":
                s.update(state="waiting", words=f"Waiting: {CANARY}'s bring-up needs a look first")
            elif a.owed_h is None:
                s.update(state="waiting", words=f"Waiting for {CANARY} to try the newest Kit")
            else:
                s.update(state="waiting", words=f"In the queue: {CANARY} has tried it")
        status[a.repo] = s

    # A newer bring-up superseding an older red one: the older branch goes once the newer one lands
    for a in apps:
        newest = open_for.get(a.repo)
        for l in a.lifts:
            if newest and l.branch != newest.branch and next_step(l.runs) == "FAILED" and next_step(newest.runs) == "MERGE":
                actions.append(("tidy", a.repo, l.branch))

    return {"actions": actions, "stage": stage, "apps": status}


def stand_of(pin: str | None, kit_main: str, compare: dict | None) -> tuple[str, int]:
    """(stand, behind) for a pin, from the compare answer pin...main (None: the Kit hasn't the pin)."""
    if pin is None:
        return "none", 0
    if pin == kit_main:
        return "current", 0
    if compare is None:
        return "unknown", 0
    if compare.get("behind_by", 0) > 0:
        return "kitbranch", compare.get("ahead_by", 0)
    behind = compare.get("ahead_by", 0)
    if behind == 0:
        return "current", 0
    files = [f.get("filename", "") for f in compare.get("files", [])]
    # GitHub lists at most 300 files: a longer list is taken as touching the apps
    if len(files) < 300 and not any(builds_apps(p) for p in files):
        return "quiet", behind
    return "behind", behind


# ---- GitHub -------------------------------------------------------------------------------------

API = "https://api.github.com"


class GH:
    def __init__(self, token: str):
        self.token = token

    def call(self, method: str, path: str, body: dict | None = None, ok=(200, 201, 204)):
        req = urllib.request.Request(API + path, method=method,
                                     data=json.dumps(body).encode() if body is not None else None)
        req.add_header("Accept", "application/vnd.github+json")
        req.add_header("X-GitHub-Api-Version", "2022-11-28")
        req.add_header("Authorization", f"Bearer {self.token}")
        req.add_header("User-Agent", "Cerniera-Telaio")
        if body is not None:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                text = r.read().decode() or "null"
                return r.status, json.loads(text)
        except urllib.error.HTTPError as e:
            text = e.read().decode() or "null"
            try:
                data = json.loads(text)
            except ValueError:
                data = {"message": text}
            if e.code in ok:
                return e.code, data
            raise RuntimeError(f"{method} {path}: {e.code} {data.get('message') if isinstance(data, dict) else data}")

    def get(self, path, ok=(200,)):
        return self.call("GET", path, ok=ok + (404,))


def iso(t: float) -> str:
    return datetime.fromtimestamp(t, timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def ts(s: str) -> float:
    return datetime.strptime(s, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc).timestamp()


def read_studio(gh: GH):
    _, main = gh.get(f"/repos/{ORG}/{KIT}/branches/main")
    kit_main = main["commit"]["sha"]
    repos = []
    page = 1
    while True:
        _, batch = gh.get(f"/orgs/{ORG}/repos?per_page=100&page={page}")
        repos += batch
        if len(batch) < 100:
            break
        page += 1
    now = time.time()
    compares: dict[str, dict | None] = {}
    apps: list[App] = []
    for r in sorted(repos, key=lambda r: r["name"].lower()):
        name = r["name"]
        if r.get("archived") or name == KIT or name.endswith(".github.io"):
            continue
        code, entry = gh.get(f"/repos/{ORG}/{name}/contents/kit?ref=main")
        if code != 200 or not isinstance(entry, dict) or entry.get("type") != "submodule":
            continue
        pin = entry["sha"]
        if pin != kit_main and pin not in compares:
            c, cmp = gh.get(f"/repos/{ORG}/{KIT}/compare/{pin}...{kit_main}")
            compares[pin] = cmp if c == 200 else None
        stand, behind = stand_of(pin, kit_main, compares.get(pin))
        lifts = []
        c, refs = gh.get(f"/repos/{ORG}/{name}/git/matching-refs/heads/{PREFIX}")
        for ref in (refs if c == 200 else []):
            sha = ref["object"]["sha"]
            branch = ref["ref"].removeprefix("refs/heads/")
            _, commit = gh.get(f"/repos/{ORG}/{name}/git/commits/{sha}")
            _, tree = gh.get(f"/repos/{ORG}/{name}/git/trees/{commit['tree']['sha']}")
            kit = next((t["sha"] for t in tree.get("tree", []) if t["path"] == "kit" and t["type"] == "commit"), "")
            made = ts(commit["committer"]["date"])
            _, runs = gh.get(f"/repos/{ORG}/{name}/actions/runs?head_sha={sha}&per_page=30")
            rs = [(w["name"], w["status"], w["conclusion"]) for w in (runs or {}).get("workflow_runs", [])]
            again = [w["id"] for w in (runs or {}).get("workflow_runs", [])
                     if w["status"] == "completed" and w["conclusion"] in ("failure", "timed_out") and w.get("run_attempt", 1) < 2]
            lifts.append(Lift(branch, sha, kit, (now - made) / 60, rs, again))
        apps.append(App(name, pin, stand, behind, lifts))

    # What Collaudo's main has already tried, and since when each app has been owed it
    canary = next((a for a in apps if a.repo == CANARY), None)
    tried = canary.pin if canary and canary.stand in ("current", "quiet", "behind") else None
    if tried:
        landings = pin_moves(gh, CANARY, 100)
        for a in apps:
            if a.repo == CANARY or a.stand != "behind" or a.pin == tried:
                continue
            if (a.pin, tried) not in compares:
                c, cmp = gh.get(f"/repos/{ORG}/{KIT}/compare/{a.pin}...{tried}")
                compares[(a.pin, tried)] = cmp if c == 200 else None
            if stand_of(a.pin, tried, compares[(a.pin, tried)])[0] != "behind":
                continue
            since = owed_since(landings, next(iter(pin_moves(gh, a.repo, 1)), None))
            a.owed_h = max(0.0, (now - since) / 3600) if since is not None else None
    return kit_main, tried, apps


def pin_moves(gh: GH, repo: str, n: int) -> list[float]:
    """When a repo's main moved its Kit pin, newest first."""
    c, commits = gh.get(f"/repos/{ORG}/{repo}/commits?sha=main&path=kit&per_page={n}")
    return [ts(x["commit"]["committer"]["date"]) for x in commits] if c == 200 and commits else []


def lift(gh: GH, repo: str, kit: str) -> str:
    branch = PREFIX + kit[:7]
    _, ref = gh.get(f"/repos/{ORG}/{repo}/git/ref/heads/main")
    main = ref["object"]["sha"]
    _, commit = gh.get(f"/repos/{ORG}/{repo}/git/commits/{main}")
    _, tree = gh.call("POST", f"/repos/{ORG}/{repo}/git/trees", {
        "base_tree": commit["tree"]["sha"],
        "tree": [{"path": "kit", "mode": "160000", "type": "commit", "sha": kit}]})
    _, new = gh.call("POST", f"/repos/{ORG}/{repo}/git/commits", {
        "message": f"Kit up to {kit[:7]} (Telaio, automatic)",
        "tree": tree["sha"], "parents": [main]})
    code, _ = gh.call("POST", f"/repos/{ORG}/{repo}/git/refs",
                      {"ref": f"refs/heads/{branch}", "sha": new["sha"]}, ok=(201, 422))
    return branch


def dispatch(gh: GH, repo: str, branch: str):
    """Starts Build APK on a branch whose build only runs on main (Solco)."""
    gh.call("POST", f"/repos/{ORG}/{repo}/actions/workflows/build.yml/dispatches", {"ref": branch}, ok=(204,))


def merge(gh: GH, repo: str, branch: str, kit: str) -> str:
    code, data = gh.call("POST", f"/repos/{ORG}/{repo}/merges", {
        "base": "main", "head": branch,
        "commit_message": f"Merge {branch}: Kit up to {kit[:7]} (Telaio, green on the branch)"}, ok=(201, 204, 404, 409))
    if code == 409:
        return "conflict"
    if code in (201, 204):
        gh.call("DELETE", f"/repos/{ORG}/{repo}/git/refs/heads/{branch}", ok=(204, 404, 422))
        return "merged"
    return "gone"


def write_state(token: str, repo_slug: str, state: dict):
    """telaio.json on the telaio-state branch, written with the workflow's own token (no CI follows)."""
    gh = GH(token)
    path = f"/repos/{repo_slug}/contents/{STATE_FILE}"
    code, old = gh.get(f"{path}?ref={STATE_BRANCH}")
    sha = old.get("sha") if code == 200 else None
    if code == 200:
        prev = json.loads(base64.b64decode(old["content"]))
        # Only a change in where things stand is written; the time it was checked alone isn't
        if {k: v for k, v in prev.items() if k != "checked"} == {k: v for k, v in state.items() if k != "checked"}:
            return False
    else:
        # First run: the branch starts on its own, sharing nothing with main
        c, _ = gh.get(f"/repos/{repo_slug}/git/ref/heads/{STATE_BRANCH}")
        if c == 404:
            _, blob = gh.call("POST", f"/repos/{repo_slug}/git/blobs", {"content": "Telaio's state, read by Officina. Written by the Telaio workflow.\n", "encoding": "utf-8"})
            _, tree = gh.call("POST", f"/repos/{repo_slug}/git/trees", {"tree": [{"path": "README.md", "mode": "100644", "type": "blob", "sha": blob["sha"]}]})
            _, commit = gh.call("POST", f"/repos/{repo_slug}/git/commits", {"message": "Telaio state", "tree": tree["sha"], "parents": []})
            gh.call("POST", f"/repos/{repo_slug}/git/refs", {"ref": f"refs/heads/{STATE_BRANCH}", "sha": commit["sha"]})
    body = {"message": f"Telaio: {state['stage']}", "branch": STATE_BRANCH,
            "content": base64.b64encode((json.dumps(state, indent=1, sort_keys=True) + "\n").encode()).decode()}
    if sha:
        body["sha"] = sha
    gh.call("PUT", path, body)
    return True


def main() -> int:
    token = os.environ.get("TELAIO_TOKEN", "").strip()
    own = os.environ.get("GITHUB_TOKEN", "").strip()
    slug = os.environ.get("GITHUB_REPOSITORY", f"{ORG}/{KIT}")
    release = os.environ.get("RELEASE", "").lower() == "true"
    now = time.time()
    if not token:
        msg = ("The TELAIO_TOKEN secret isn't set in the Kit repo, so nothing is brought up. Add a fine-grained token "
               "for cerniera-studio with Contents and Actions: Read and write on every app.")
        print(msg)
        if own:
            write_state(own, slug, {"checked": iso(now), "stage": "notoken", "problem": msg, "apps": {}})
        return 1
    gh = GH(token)
    until = now + STAY_MIN * 60
    while True:
        busy = one_pass(gh, own, slug, release)
        if not busy or time.time() + LOOK_EVERY_MIN * 60 > until:
            return 0
        time.sleep(LOOK_EVERY_MIN * 60)


def one_pass(gh: GH, own: str, slug: str, release: bool) -> bool:
    """Reads, plans, acts and writes the state once. True while a bring-up is still being checked."""
    now = time.time()
    kit_main, tried, apps = read_studio(gh)
    p = plan(apps, kit_main, tried, release)
    done = []
    for a in p["actions"]:
        try:
            if a[0] == "lift":
                b = lift(gh, a[1], a[2])
                p["apps"][a[1]].update(state="lifting", branch=b, words=f"Waiting for its build to start on {b}")
            elif a[0] == "dispatch":
                dispatch(gh, a[1], a[2])
            elif a[0] == "retry":
                for run in a[3]:
                    gh.call("POST", f"/repos/{ORG}/{a[1]}/actions/runs/{run}/rerun-failed-jobs", ok=(201,))
            elif a[0] == "merge":
                r = merge(gh, a[1], a[2], a[3])
                if a[1] in p["apps"]:
                    if r == "conflict":
                        p["apps"][a[1]].update(state="conflict", branch=a[2], words=f"Green, but main changed the Kit meanwhile, so {a[2]} no longer merges; it is left on the branch")
                    elif p["apps"][a[1]]["state"] == "landing":
                        p["apps"][a[1]].update(state="landed", words=f"Brought up to {a[3][:7]}: on main, main's build follows")
            elif a[0] == "tidy":
                gh.call("DELETE", f"/repos/{ORG}/{a[1]}/git/refs/heads/{a[2]}", ok=(204, 404, 422))
            done.append(" ".join(a[:3]))
        except Exception as e:  # one app failing never stops the rest
            print(f"{a}: {e}", file=sys.stderr)
            if a[1] in p["apps"]:
                p["apps"][a[1]].update(state="error", words=f"Telaio couldn't {a[0]} it: {e}")
    dues = []
    for s in p["apps"].values():
        owed = s.pop("owedH", None)
        if owed is not None and s["state"] == "waiting":
            # To the minute: the state is written only when it changes, and this never drifts
            due = round((now + (WAIT_HOURS - owed) * 3600) / 60) * 60
            s["due"] = iso(due)
            dues.append(due)
    state = {
        "checked": iso(now), "kit": kit_main, "tried": tried, "stage": p["stage"], "canary": CANARY,
        "releaseAt": iso(min(dues)) if dues else None,
        "apps": p["apps"], "problem": None,
    }
    print(json.dumps({"stage": p["stage"], "done": done}, indent=1), flush=True)
    if own:
        write_state(own, slug, state)
    return any(s["state"] in ("lifting", "landing", "landed") for s in p["apps"].values())


if __name__ == "__main__":
    sys.exit(main())
