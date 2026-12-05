# The family catalog

How the manager learns which apps exist. The rules are in `STANDARD.md` of EsteemWorks.Kit, section 11; this folder
holds the builder and what it writes.

| File | What |
| --- | --- |
| `build_catalog.py` | Reads the public repositories of `esteemworks`, takes the newest release of each that carries `esteemworks-app.json`, checks it and writes `android.json`, `windows.json` and `index.json`. Python's standard library only |
| `website-workflow.yml` | The workflow that runs it every hour in the website's repository and commits the result for GitHub Pages. Moves there together with a copy of the builder once the author gives the go |
| `fixture/` | Releases as the GitHub API answers, for a test without the network: `python build_catalog.py --fixture fixture --out <folder>`. Expected: 2 apps, 6 warnings. `LaternaRelease` holds Laterna's real `esteemworks-app.json` from a test run of its workflow (empty notes) and shows that a second repository cannot take an id that is already used |

## android.json

What the manager reads, from `https://esteemworks.github.io/catalog/android.json`:

```json
{
  "schema": 1,
  "os": "android",
  "generated": "2026-12-05T02:17:00Z",
  "apps": [
    {
      "id": "laterna",
      "name": { "en": "Laterna", "de": "Laterna" },
      "summary": { "en": "...", "de": "..." },
      "repository": "esteemworks/Laterna",
      "releases": {
        "stable": {
          "version": "32.87.1",
          "released": "2026-12-01",
          "page": "https://github.com/esteemworks/Laterna/releases/tag/v32.87.1",
          "notes": { "en": "..." },
          "builds": [
            {
              "tags": ["android-tv", "google-tv"],
              "package": "io.github.esteemworks.laterna",
              "versionCode": 247701,
              "minSdk": 21,
              "certificateSha256": "<64 hex digits>",
              "replaces": [],
              "banner": "<download address>",
              "files": [ { "abi": "armeabi-v7a", "url": "<download address>", "sha256": "<64 hex digits>", "size": 29000000 } ]
            }
          ]
        },
        "prerelease": { "...": "the same, only when a pre-release is newer than the stable release" }
      }
    }
  ]
}
```

- Head (`id`, `name`, `summary`) comes from the stable release, or from the pre-release when there is no stable one
- A release whose manifest does not pass the checks is left out with a warning in the workflow's log; the newest
  release before it that passes stays in the catalog, so a broken release never takes an app away from the TVs
- Unknown tags, operating systems and fields are skipped, as section 11 says
- Empty notes are left out; they are no reason to drop a release
- An id or package already used by another repository is left out with a warning; repositories are read in name order
