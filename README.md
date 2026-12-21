# StatusHUD

A Discord Rich Presence app for Android with a gamer-HUD interface: a live status card, rounded input panels,
a Quick Settings tile and a one-tap Start/Stop HUD button.

- Your Discord login is stored in the app and survives restarts, process kills and tile taps. Gateway or network
  errors never log you out; only **Logout** clears it.
- The Quick Settings tile toggles the HUD in the background with the saved token.
- Every push builds an APK via GitHub Actions (*Actions → latest run → Artifacts → StatusHUD-apk*).

Based on [Konzumik/discord-rpc-android](https://github.com/Konzumik/discord-rpc-android) (MIT, see [LICENSE](LICENSE)).
