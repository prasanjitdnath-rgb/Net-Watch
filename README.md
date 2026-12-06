# NetWatch

Android network monitor. Uses a local VPN (no remote server, nothing leaves your phone) to log traffic of one, several or all apps:

- Destination (IP / domain / port) of everything an app **sends**
- Source (IP / domain / port) of everything an app **receives**
- Text/file details: HTTP request lines, headers, file names, upload/body preview, DNS lookups, TLS server names
- Per-app selection, search, filters, top-destination stats, CSV export

## Build the APK with GitHub
1. Create a new GitHub repository and push this folder to `main`.
2. Open **Actions → Build APK** (runs automatically on push). 
3. Download `NetWatch-APK` from the run's Artifacts (debug + release APK).
4. Tag `v1.0.0` to also publish APKs under **Releases**.

## Notes
- HTTPS/TLS payloads are encrypted; you see domain, size and timing, not content.
- IPv4 only. Only monitor devices/apps you own or are authorised to inspect.
