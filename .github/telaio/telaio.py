#!/usr/bin/env python3
"""
Telaio, automatic (12 Dec 2026): every app follows Kit main without a tap.

Each run (on a push to Kit main, every 15 minutes, or from Officina's Release):

1. Reads Kit main and every studio app that pins the Kit (`kit` submodule on its main).
2. Works out where each app stands. A pin with only text changes behind it (nothing under kit/kit,
   the only folder apps build) counts as current: rebuilding 13 apps for a CLAUDE.md line changes
   nothing in any of them. A pin holding Kit commits that aren't on Kit main is never moved.
3. Collaudo goes first. A Kit change is brought up there, and the rest follow once Collaudo has had it
   on main for 24 hours, or sooner when Mechack taps Release in Officina.
4. A bring-up is the same as Telaio's tap: a branch `telaio-kit-<sha>` from the app's main whose only
   commit moves the `kit` gitlink; the app's CI runs there (started by hand when its build only runs on
   main); once every run is green it is merged into main and the branch removed. A red run, or a merge
   conflict, leaves it on the branch and main untouched.
5. Writes where everything stands to telaio.json on Kit's `telaio-state` branch, which Officina reads.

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


@dataclass
class App:
    repo: str
    pin: str | None
    # current | quiet | behind | kitbranch | unknown
    stand: str
    behind: int = 0
    lifts: list = field(default_factory=list)


def next_step(runs) -> str:
    """WAIT, MERGE or FAILED, exactly as Officina's Telaio.next."""
    if any(s == "completed" and c not in ("success", "skipped", "neutral") for _, s, c in runs):
        return "FAILED"
    if not any(n == "Build APK" for n, _, _ in runs):
        return "WAIT"
    if any(s != "completed" for _, s, _ in runs):
        return "WAIT"
    return "MERGE"


def plan(apps: list[App], kit_main: str, canary_since_h: float | None, release: bool) -> dict:
    """
    What to do this run, and where everything stands.
    canary_since_h: hours since Collaudo's main last moved its Kit pin (None if unknown).
    Returns {"actions": [...], "stage": ..., "apps": {repo: {...}}}.
    Actions: ("lift", repo), ("dispatch", repo, branch), ("merge", repo, branch, kit), ("tidy", repo, branch).
    """
    actions: list[tuple] = []
    status: dict[str, dict] = {}
    by = {a.repo: a for a in apps}
    canary = by.get(CANARY)

    # Bring-ups already under way land whatever the stage: they were started for a reason.
    # The one that speaks for an app: any still in flight (whatever Kit it pins: it lands first, and a
    # next one follows only if the app is still behind), else a red one for Kit main itself. A red one
    # for an older Kit doesn't stop a new bring-up: the newer Kit may be the fix.
    open_for: dict[str, Lift] = {}
    for a in apps:
        for l in a.lifts:
            step = next_step(l.runs)
            if step == "MERGE":
                actions.append(("merge", a.repo, l.branch, l.kit))
            elif step == "WAIT" and not l.runs and l.age_min >= DISPATCH_AFTER_MIN:
                actions.append(("dispatch", a.repo, l.branch))
        live = [l for l in a.lifts if next_step(l.runs) != "FAILED"]
        red = [l for l in a.lifts if next_step(l.runs) == "FAILED" and l.kit == kit_main]
        if live or red:
            open_for[a.repo] = max(live, key=lambda l: -l.age_min) if live else red[0]

    def lifting(a: App) -> dict | None:
        """Where an app's newest bring-up stands, if it has one for Kit main."""
        l = open_for.get(a.repo)
        if l is None:
            return None
        step = next_step(l.runs)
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
        stage = "released" if release or (canary_since_h is not None and canary_since_h >= WAIT_HOURS) else "waiting"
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
            go = a.repo == CANARY or stage == "released" or canary is None
            if go:
                actions.append(("lift", a.repo))
                s.update(state="lifting", words="Being brought up to Kit main")
            elif stage == "held":
                s.update(state="waiting", words=f"Waiting: {CANARY}'s bring-up went red")
            else:
                s.update(state="waiting", words=f"Waiting for {CANARY} to have it first")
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
            lifts.append(Lift(branch, sha, kit, (now - made) / 60, rs))
        apps.append(App(name, pin, stand, behind, lifts))
    return kit_main, apps


def canary_since(gh: GH) -> float | None:
    """Hours since Collaudo's main last changed its Kit pin."""
    c, commits = gh.get(f"/repos/{ORG}/{CANARY}/commits?sha=main&path=kit&per_page=1")
    if c != 200 or not commits:
        return None
    return (time.time() - ts(commits[0]["commit"]["committer"]["date"])) / 3600


def lift(gh: GH, repo: str, kit_main: str) -> str:
    branch = PREFIX + kit_main[:7]
    _, ref = gh.get(f"/repos/{ORG}/{repo}/git/ref/heads/main")
    main = ref["object"]["sha"]
    _, commit = gh.get(f"/repos/{ORG}/{repo}/git/commits/{main}")
    _, tree = gh.call("POST", f"/repos/{ORG}/{repo}/git/trees", {
        "base_tree": commit["tree"]["sha"],
        "tree": [{"path": "kit", "mode": "160000", "type": "commit", "sha": kit_main}]})
    _, new = gh.call("POST", f"/repos/{ORG}/{repo}/git/commits", {
        "message": f"Kit up to {kit_main[:7]}, Kit main (Telaio, automatic)",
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
    kit_main, apps = read_studio(gh)
    since = canary_since(gh)
    p = plan(apps, kit_main, since, release)
    done = []
    for a in p["actions"]:
        try:
            if a[0] == "lift":
                b = lift(gh, a[1], kit_main)
                p["apps"][a[1]].update(state="lifting", branch=b, words=f"Waiting for its build to start on {b}")
            elif a[0] == "dispatch":
                dispatch(gh, a[1], a[2])
            elif a[0] == "merge":
                r = merge(gh, a[1], a[2], a[3])
                if a[1] in p["apps"]:
                    if r == "conflict":
                        p["apps"][a[1]].update(state="conflict", branch=a[2], words=f"Green, but main changed the Kit meanwhile, so {a[2]} no longer merges; it is left on the branch")
                    elif a[3] == kit_main:
                        p["apps"][a[1]].update(state="landed", words=f"Brought up to {kit_main[:7]}: on main, main's build follows")
            elif a[0] == "tidy":
                gh.call("DELETE", f"/repos/{ORG}/{a[1]}/git/refs/heads/{a[2]}", ok=(204, 404, 422))
            done.append(" ".join(a[:3]))
        except Exception as e:  # one app failing never stops the rest
            print(f"{a}: {e}", file=sys.stderr)
            if a[1] in p["apps"]:
                p["apps"][a[1]].update(state="error", words=f"Telaio couldn't {a[0]} it: {e}")
    state = {
        "checked": iso(now), "kit": kit_main, "stage": p["stage"], "canary": CANARY,
        "canarySince": iso(now - since * 3600) if since is not None else None,
        "releaseAt": iso(now + (WAIT_HOURS - since) * 3600) if since is not None and p["stage"] == "waiting" else None,
        "apps": p["apps"], "problem": None,
    }
    print(json.dumps({"stage": p["stage"], "done": done}, indent=1))
    if own:
        write_state(own, slug, state)
    return 0


if __name__ == "__main__":
    sys.exit(main())
