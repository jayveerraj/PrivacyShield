# PrivacyShield

One Android app to block ads and trackers in all apps and see what every app connects to.
It runs a single local VPN, so blocking, tracker protection and the network log always work together.

Based on [RethinkDNS](https://github.com/celzero/rethink-app) by Celzero (Apache-2.0).

**Download:** [PrivacyShield.apk](https://github.com/jayveerraj/PrivacyShield/releases/latest/download/PrivacyShield.apk)

## Features

- Firewall per app (block Wi-Fi, mobile data, or both)
- DNS-based ad and tracker blocking for all apps, no root needed
- Filter lists (Configure → Filter lists): turn preset lists on or off, add any list by URL
  (hosts, plain domains, `*.domain` or `||domain^` format), update now or automatically
  (every 6 hours to every week, optionally only on Wi-Fi).
- App trackers (Configure → App trackers): blocks known tracking companies inside apps, shows
  which apps tried to contact which companies (last 24 hours or 7 days, from the DNS log), and
  lets you turn tracker blocking off for a single app that stops working. Strict mode also
  blocks advertising and analytics trackers known from websites.
- Blocked requests (Configure → Blocked requests): everything blocked recently, newest first,
  searchable by app or domain. **Allow once** lets a domain through for 5 minutes or 1 hour, in
  one app or in all apps, and wins over every list and rule. **Always allow** adds a permanent
  Trust rule, for one app or all apps.
- Block notifications: a quiet notification per app (at most once a minute) when something is
  blocked, with **Allow once** (the latest blocked domain, 5 minutes) and **Pause 5 min**
  (everything in that app). Can be turned off on the Blocked requests screen.
- Network log: which app connected to which domain/IP, when, and whether it was blocked
- Encrypted DNS (DoH, DoT, DNSCrypt, ODoH) and optional WireGuard

## Roadmap

1. Own repository, branding and signed builds (done)
2. Filter lists (done): preset lists (AdGuard DNS, StevenBlack, EasyList, EasyPrivacy, HaGeZi, OISD, Peter Lowe, 1Hosts), custom URLs, automatic updates
3. App tracking protection (done): tracker company names per app, per-app exceptions
4. Blocked requests with "allow once" (temporary) and "always allow" (done)

## Limits

- Ads served from the same domain as the content (for example YouTube) cannot be blocked this way.
- The log shows where data goes and how much, not its content: most traffic is HTTPS.
- Android allows only one VPN at a time.

## Building

The de-googled `fdroid` flavor is built: `./gradlew :app:assembleFdroidFullRelease`.
GitHub Actions builds every push to `main` and signs it when the `PRIVACYSHIELD_*` secrets exist.

## License

GPL-3.0 ([LICENSE](LICENSE)). Code from RethinkDNS keeps its Apache-2.0 license and copyright notices ([LICENSE-APACHE-2.0](LICENSE-APACHE-2.0)).

### Data sources

Not included in this repository; the app downloads them from their publishers and keeps them up to date.

- Filter lists: each list's own license (shown on its website).
- App tracker list: [tracker-blocklists](https://github.com/duckduckgo/tracker-blocklists) by Duck Duck Go, Inc., CC BY-NC-SA 4.0.
- Web tracker list: [disconnect-tracking-protection](https://github.com/disconnectme/disconnect-tracking-protection) by Disconnect, Inc., CC BY-NC-SA 4.0.

Both tracker lists are non-commercial: PrivacyShield must stay free and without ads while it uses them.
