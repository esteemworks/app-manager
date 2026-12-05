# Security

## Reporting

Report a vulnerability privately through GitHub: this repository, **Security**, **Report a vulnerability**. Please do
not open a public issue for it.

## Supported versions

Only the latest release.

## Design notes

| Topic | How EsteemWorks handles it |
| --- | --- |
| Where apps come from | Only from the family's catalog on `esteemworks.github.io`, which the website's workflow builds from the releases of the organization's public repositories (EsteemWorks.Kit, `STANDARD.md`, section 11). An app's package must be `io.github.esteemworks.<app>`; the catalog builder leaves out every release that does not pass its checks |
| Before an install | The download's SHA-256 must match the catalog, its package name must be the one the release names, and its signing certificate must be the one the release names. Only then does the file go into Android's installer, which checks the signature once more and refuses an update signed with another key |
| A copy from another source | Recognised by its certificate and shown as such. It is never replaced silently: "Reinstall" says that its settings are lost, and Android asks before it is removed |
| Silent updates | Android 12 and later let the manager update without a question only the apps it installed itself. On Android 14 it asks to be their update owner, so no other store replaces them unasked. Everything else needs a yes on the screen |
| Permissions | `INTERNET` for GitHub; `REQUEST_INSTALL_PACKAGES`, which you grant once; `UPDATE_PACKAGES_WITHOUT_USER_ACTION` and `ENFORCE_UPDATE_OWNERSHIP` for the silent updates above; `REQUEST_DELETE_PACKAGES` for Uninstall, where Android asks every time; `QUERY_ALL_PACKAGES` to see the family's apps; `RECEIVE_BOOT_COMPLETED` to keep the daily check planned |
| Signing key | Kept outside the repository and backed up. The release workflow fails if an APK is signed with any other key |
| Libraries | None; only Android's platform and the Kotlin standard library |
