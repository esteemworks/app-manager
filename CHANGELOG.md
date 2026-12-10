# Changelog

What changed for the user, newest first. The release workflow takes the section of a version as the notes of its
release and of its `esteemworks-app.json`.

## 0.1.9 (2026-12-10)

- A check, by hand or on its own, reads the catalog from the server, not from GitHub's cache of up to 10 minutes: a new release shows at once

## 0.1.8 (2026-12-08)

- "What's new" opens a page of its own, and the remote reads a long text there to its end: Down moves on by a screen less one line, so no line is skipped, and leaves at the end
- Kit piece `ReadingPane` version 1

## 0.1.7 (2026-12-07)

- Updates install on their own: the manager checks every 6 hours, also after a restart of the TV, and installs while the TV rests, never into the app in use. While the manager is open, the other apps' updates go at once
- An app Android will update only with a question says so on its tile and its page; after that one confirmed update the manager updates it on its own
- Lists fade at their edges instead of ending in a cut, and a long list shows a thin track while it moves
- The title of a page stays in place while its rows scroll
- "This device" opens a page of choices with the one in use checked, instead of stepping through them on each press

## 0.1.6 (2026-12-06)

- Coming back to the manager after a quarter of an hour or more, it asks for new versions at once, so a release out since then shows without pressing "Check for updates"

## 0.1.5 (2026-12-06)

- The focus is lit white from the upper left like in the other apps of the family, the warm tone only at its lower right

## 0.1.4 (2026-12-06)

- Versions, the device and privacy are plain facts at the end of a page, no longer rows that looked reachable while the remote skipped them
- The manager's own update is the first row of Settings while it waits
- What to know before installing stands plainly under the title, without a card that looked like a button
- Buttons and badges have rounded corners instead of round ends

## 0.1.3 (2026-12-06)

- An icon of its own that fills Google TV's round icons, instead of the banner with white edges around it
- The status line counts the manager's own update too, which waits under Settings

## 0.1.2 (2026-12-06)

- Installs an app even when an older copy with another key is still on the TV where it cannot be seen (for a hidden user, say): it is removed first, with Android's question, instead of the install failing
- "Reinstall from EsteemWorks" removes a copy for every user, so a copy left elsewhere on the TV no longer blocks it
- When Android still refuses an install for a copy with another key, it says so in words

## 0.1.1 (2026-12-05)

- An Android TV with the old home screen (such as a Grundig with Android 11) is no longer taken for a Google TV
- The last row of tiles and the last row of a page keep a margin to the panel's edge when the list scrolls to them
- Says before the download when the TV has too little room, in megabytes, instead of failing late with Android's words
- German: the setting for pre-releases reads clearer

## 0.1.0 (2026-12-05)

- First version: the family's apps on this device and those that could be, from the catalog on GitHub
- Install, update, open and uninstall; each app's page shows what is new and where its source code is
- Checks every download against its SHA-256 and the app's signing key before Android installs it
- Updates apps it installed itself once a day without a question (Android 12 and later), switchable under Settings
- Recognises a copy from another source and offers to reinstall it from EsteemWorks
- Moves an app from its old id to the family's id (such as TV Home to Andito Launcher)
- Pre-releases on request, the kind of device by hand, English and German
