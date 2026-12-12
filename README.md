# PrivacyShield

One Android app to block ads and trackers in all apps and see what every app connects to.
It runs a single local VPN, so blocking, tracker protection and the network log always work together.

Based on [RethinkDNS](https://github.com/celzero/rethink-app) by Celzero (Apache-2.0).

**Download:** [PrivacyShield.apk](https://github.com/jayveerraj/PrivacyShield/releases/latest/download/PrivacyShield.apk)

## Features

**Blocking**
- Firewall per app (block Wi-Fi, mobile data, or both) and encrypted DNS (default: Quad9 over DoH)
- Filter lists (Configure → Filter lists): preset lists, any list by URL (hosts, plain domains,
  `*.domain`, `||domain^`, or IPv4 address lists), automatic updates (6 hours to weekly, optionally Wi-Fi only)
- My blocklist / My allowlist, edited in the app; allowlists (including the presets that fix
  shopping links and link shorteners) also override tracker blocking
- Apps without ad blocking: banking and payment apps are suggested first
- Stops browsers and apps bypassing the lists with their own encrypted DNS
- CNAME uncloaking: a tracker hidden behind a site's own subdomain is blocked too
- IP blocklists: Spamhaus DROP on by default, FireHOL Level 1 optional; private networks are never blocked
- Family mode: enforced SafeSearch on Google and Bing, Restricted Mode on YouTube
- App trackers (Configure → App trackers): blocks known tracking companies in every app, with
  per-app exceptions; strict mode, also automatic on Wi-Fi networks you haven't trusted

**When something breaks**
- Blocked requests: everything blocked recently, searchable; **Allow once** (5 minutes or 1 hour,
  one app or all apps, wins over every list and rule) and **Always allow** (permanent Trust rule)
- Quiet notification per app when something is blocked, with **Allow once** and **Pause 5 min**
- Quick Settings tile and home screen widget: pause all blocking for 5 minutes

**Seeing what apps do**
- Last 24 hours dashboard on the Configure screen
- Which apps contacted which tracking companies (24 hours or 7 days), shareable as CSV
- App scan: tracking code built into installed apps and the sensitive permissions they have, as a grade
- Alerts: an app contacting a new country, an app uploading more than 100 MB a day, weekly summary
- New app notification with **Block internet** and **Don't block ads**
- Network log of every connection

**Upkeep**
- Checks this repository once a day for a newer signed build
- App backup includes all PrivacyShield settings and your own lists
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
- Tracker code signatures for the app scan: [Exodus Privacy](https://reports.exodus-privacy.eu.org/en/trackers/).
- IP lists: [Spamhaus DROP](https://www.spamhaus.org/blocklists/do-not-route-or-peer/) and [FireHOL](https://github.com/firehol/blocklist-ipsets), under their own terms.

Both tracker lists are non-commercial: PrivacyShield must stay free and without ads while it uses them.
