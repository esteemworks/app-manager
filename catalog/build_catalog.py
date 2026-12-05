#!/usr/bin/env python3
"""Builds the family catalog (STANDARD section 11) from the releases of the organization's public repositories.

Every public repository whose newest release carries `esteemworks-app.json` is in the catalog; every other is not.
Writes one catalog per operating system and an index:

    <out>/android.json   the Android builds, with every asset name resolved to its download address
    <out>/windows.json   empty until a manager for Windows exists
    <out>/index.json     schema, catalogs and the fixed list of tags

Only the standard library, so the workflow needs nothing but Python. Run by the website's workflow once a day and
after every release, with the workflow's own token:

    python build_catalog.py --org esteemworks --out catalog

For a test without the network, `--fixture <dir>` reads `repos.json` and `<repo>/releases.json` with the assets
beside them, in the same shape the GitHub API answers.
"""
import argparse
import datetime
import json
import os
import re
import sys
import urllib.request

SCHEMA = 1
TAGS = ["android-tv", "google-tv", "fire-tv", "android-automotive", "android-phone", "android-tablet", "windows"]
OS_NAMES = ["android", "windows"]
PACKAGE = re.compile(r"^io\.github\.esteemworks\.[a-z][a-z0-9_]*$")
HEX64 = re.compile(r"^[0-9a-f]{64}$")
ABIS = ["arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal"]
MANIFEST = "esteemworks-app.json"

warnings = []


def warn(text):
    warnings.append(text)
    print("warning: " + text, file=sys.stderr)


class Source:
    """Where repositories, releases and assets come from: the GitHub API or a folder of fixtures."""

    def __init__(self, org, token=None, fixture=None):
        self.org = org
        self.token = token
        self.fixture = fixture

    def _get(self, url, raw=False):
        request = urllib.request.Request(url, headers={"User-Agent": "esteemworks-catalog"})
        request.add_header("Accept", "application/octet-stream" if raw else "application/vnd.github+json")
        if self.token:
            request.add_header("Authorization", "Bearer " + self.token)
        with urllib.request.urlopen(request, timeout=60) as response:
            data = response.read()
        return data if raw else json.loads(data)

    def repos(self):
        if self.fixture:
            return json.load(open(os.path.join(self.fixture, "repos.json"), encoding="utf-8"))
        found, page = [], 1
        while True:
            batch = self._get("https://api.github.com/orgs/%s/repos?type=public&per_page=100&page=%d" % (self.org, page))
            found += batch
            if len(batch) < 100:
                return found
            page += 1

    def releases(self, repo):
        if self.fixture:
            path = os.path.join(self.fixture, repo["name"], "releases.json")
            return json.load(open(path, encoding="utf-8")) if os.path.exists(path) else []
        return self._get("https://api.github.com/repos/%s/releases?per_page=30" % repo["full_name"])

    def asset(self, repo, asset):
        if self.fixture:
            return open(os.path.join(self.fixture, repo["name"], asset["name"]), "rb").read()
        return self._get(asset["url"], raw=True)


def text_pair(value, field, repo):
    """A text in English and, if given, German. A bare string counts as English."""
    if isinstance(value, str):
        value = {"en": value}
    if not isinstance(value, dict) or not isinstance(value.get("en"), str) or not value["en"].strip():
        raise ValueError("%s needs an English text" % field)
    out = {"en": value["en"].strip()}
    if isinstance(value.get("de"), str) and value["de"].strip():
        out["de"] = value["de"].strip()
    return out


def android_build(build, assets, repo):
    """Checks one Android build of a release and resolves its asset names; None if it cannot be offered."""
    block = build.get("android")
    if not isinstance(block, dict):
        raise ValueError("an android build needs its android block")
    package = block.get("package", "")
    if not PACKAGE.match(package):
        raise ValueError("package %r is not io.github.esteemworks.<app>" % package)
    code = block.get("versionCode")
    if not isinstance(code, int) or code < 1:
        raise ValueError("versionCode must be a positive number")
    cert = str(block.get("certificateSha256", "")).lower().replace(":", "")
    if not HEX64.match(cert):
        raise ValueError("certificateSha256 must be 64 hex digits")
    tags = []
    for tag in build.get("tags", []):
        if tag in TAGS and tag != "windows":
            tags.append(tag)
        else:
            warn("%s: tag %r is not an Android tag of the standard, skipped" % (repo, tag))
    if not tags:
        raise ValueError("no known tag")
    files = []
    for f in block.get("files", []):
        name = f.get("asset")
        digest = str(f.get("sha256", "")).lower()
        abi = f.get("abi", "universal")
        if abi not in ABIS:
            warn("%s: abi %r unknown, file skipped" % (repo, abi))
            continue
        if name not in assets:
            raise ValueError("asset %r is not in the release" % name)
        if not HEX64.match(digest):
            raise ValueError("sha256 of %r must be 64 hex digits" % name)
        files.append({"abi": abi, "url": assets[name]["browser_download_url"], "sha256": digest,
                      "size": assets[name].get("size", 0)})
    if not files:
        raise ValueError("no installable file")
    banner = block.get("banner")
    out = {
        "tags": tags,
        "package": package,
        "versionCode": code,
        "minSdk": int(block.get("minSdk", 21)),
        "certificateSha256": cert,
        "replaces": [p for p in block.get("replaces", []) if isinstance(p, str)],
        "files": files,
    }
    if banner:
        if banner in assets:
            out["banner"] = assets[banner]["browser_download_url"]
        else:
            warn("%s: banner %r is not in the release, left out" % (repo, banner))
    return out


def read_release(source, repo, release):
    """The release's manifest, checked, with its Android builds; None if the release has none."""
    assets = {a["name"]: a for a in release.get("assets", [])}
    if MANIFEST not in assets:
        return None
    manifest = json.loads(source.asset(repo, assets[MANIFEST]).decode("utf-8"))
    name = repo["full_name"]
    if manifest.get("schema") != SCHEMA:
        raise ValueError("schema %r is not %d" % (manifest.get("schema"), SCHEMA))
    head = {
        "id": str(manifest.get("id", "")).strip(),
        "name": text_pair(manifest.get("name"), "name", name),
        "summary": text_pair(manifest.get("summary"), "summary", name),
    }
    if not re.match(r"^[a-z][a-z0-9-]*$", head["id"]):
        raise ValueError("id %r must be lower case letters, digits and dashes" % head["id"])
    builds = []
    for build in manifest.get("builds", []):
        if build.get("os") not in OS_NAMES:
            warn("%s: operating system %r unknown, build skipped" % (name, build.get("os")))
            continue
        if build["os"] == "android":
            builds.append(android_build(build, assets, name))
    # Notes are a courtesy: empty ones (a test build without a CHANGELOG section) are left out, not a reason to
    # drop the release.
    notes = manifest.get("notes")
    if isinstance(notes, dict) and not str(notes.get("en", "")).strip():
        notes = None
    if isinstance(notes, str) and not notes.strip():
        notes = None
    entry = {
        "version": str(manifest.get("version", release.get("tag_name", "")).lstrip("v")),
        "released": (release.get("published_at") or "")[:10],
        "page": release.get("html_url", ""),
        "builds": builds,
    }
    if notes:
        entry["notes"] = text_pair(notes, "notes", name)
    return head, entry


def build(source):
    apps = []
    seen_ids, seen_packages = set(), set()
    for repo in sorted(source.repos(), key=lambda r: r["name"].lower()):
        if repo.get("private") or repo.get("archived"):
            continue
        name = repo["full_name"]
        stable = pre = head = None
        for release in source.releases(repo):
            if release.get("draft"):
                continue
            try:
                found = read_release(source, repo, release)
            except (ValueError, KeyError, json.JSONDecodeError) as problem:
                warn("%s %s: %s, release skipped" % (name, release.get("tag_name"), problem))
                continue
            if not found:
                continue
            if release.get("prerelease"):
                # Only a pre-release newer than the stable one counts; the API lists the newest first.
                if pre is None and stable is None:
                    pre = found
            elif stable is None:
                stable = found
                break
        if not stable and not pre:
            continue
        head = (stable or pre)[0]
        releases = {}
        for channel, found in (("stable", stable), ("prerelease", pre)):
            if found and found[1]["builds"]:
                releases[channel] = found[1]
        if not releases:
            continue
        # An id or a package belongs to one repository; a second one claiming it is left out, so the manager can
        # never mistake one app for another. Repositories are read in name order, so the result is stable.
        packages = {b["package"] for r in releases.values() for b in r["builds"]}
        if head["id"] in seen_ids or packages & seen_packages:
            warn("%s: id %r or one of its packages is already taken by another repository, left out" % (name, head["id"]))
            continue
        seen_ids.add(head["id"])
        seen_packages.update(packages)
        tags = sorted({t for r in releases.values() for b in r["builds"] for t in b["tags"]})
        topics = set(repo.get("topics", []))
        missing = [t for t in tags if t not in topics]
        if missing:
            warn("%s: the repository's topics lack %s" % (name, ", ".join(missing)))
        apps.append(dict(head, repository=name, releases=releases))
    return apps


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--org", default="esteemworks")
    parser.add_argument("--out", default="catalog")
    parser.add_argument("--fixture")
    args = parser.parse_args()
    source = Source(args.org, os.environ.get("GITHUB_TOKEN"), args.fixture)
    apps = build(source)
    now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    os.makedirs(args.out, exist_ok=True)

    def write(name, data):
        with open(os.path.join(args.out, name), "w", encoding="utf-8", newline="\n") as f:
            json.dump(data, f, ensure_ascii=False, indent=2)
            f.write("\n")

    write("android.json", {"schema": SCHEMA, "os": "android", "generated": now, "apps": apps})
    write("windows.json", {"schema": SCHEMA, "os": "windows", "generated": now, "apps": []})
    write("index.json", {"schema": SCHEMA, "generated": now, "tags": TAGS,
                         "catalogs": {"android": "android.json", "windows": "windows.json"}})
    print("%d apps in android.json, %d warnings" % (len(apps), len(warnings)))


if __name__ == "__main__":
    main()
