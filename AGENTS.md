# Contortionist: agent notes

Private Android toolkit with a Python PC helper. See `README.md` for setup, limits and test commands.

- Linear: project Pocket Toolkit, first issue OFF-188.
- `app/`: Kotlin and Compose. `net/` scans, `nfc/` handles tags and stickers, `pc/` talks to the helper, `ui/` draws.
- `pc/`: the helper and its tests.

## Rules

- `PcClient.kt` and `contortionist_pc.py` implement the same protocol. Change them together and run both test suites.
- Scan only the phone's own private Wi-Fi network.
- Stickers carry an ID and never an action, so a stranger's tag cannot control the phone.
- Do not add covert tracking, message reading or access to other people's accounts or networks.
- Work on a branch and open a pull request. Commit only with an identity the owner approved.
