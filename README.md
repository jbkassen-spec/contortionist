# Contortionist

A pocket toolkit for Android, for private use.

- **Scan:** see the devices on your Wi-Fi, a best guess at what each one is, and its common open ports.
- **Stickers:** read NFC tags, copy their data, and write stickers that run actions on your phone.
- **PC:** use the phone as a mouse, keyboard and media remote. Send files, lock the PC or shut it down.

Only scan networks you own or have permission to scan.

## Install the app

Build the APK, copy it to your phone and open it. You need JDK 17 or newer and Android SDK 35.

```
./gradlew assembleDebug
```

The file is `app/build/outputs/apk/debug/app-debug.apk`. It needs Android 8 or newer.

## Set up PC control

**Windows:** install Python 3 from python.org, then double-click `pc/start-windows.bat`. If Windows Firewall asks,
allow private networks only.

**Mac and Linux:**

```
cd pc
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
.venv/bin/python contortionist_pc.py
```

A Mac asks you to allow Accessibility access. On Linux, mouse and keyboard control needs an X11 session.

Enter the address and code from the helper window on the app's PC tab. Phone and PC must be on the same network.
Files arrive in `Downloads/Contortionist`. You can also use **Send to my PC** in any app's share menu.

To unpair every phone, start the helper with `--new-code`.

## Limits

- Android hides hardware addresses from apps, so device types are guesses from names and open ports.
- Large networks are scanned only around the phone: at most 1022 addresses.
- Copying a tag copies its stored data. It does not copy the serial number, so it cannot clone access or bank cards.
- **Resume music** works when a music app has played recently.
- A sticker works only on the phone that made it. Uninstalling the app removes what its stickers do.

## Security

- The helper answers only private network addresses, and only phones that know the pairing code.
- Traffic is encrypted with AES-256-GCM. The protocol is described at the top of `pc/contortionist_pc.py`.
- Anyone with the pairing code can control the PC. It is stored in `.contortionist/code` in your user folder.
- A sticker holds only a random ID. A tag this phone did not make runs nothing.

## Font

The app uses Manrope, under the SIL Open Font License. See `licenses/Manrope-OFL.txt`.

## Tests

```
cd pc && .venv/bin/python -m unittest
HELPER_PYTHON=$PWD/pc/.venv/bin/python ./gradlew testDebugUnitTest
```

Run the second command from the top folder. Without `HELPER_PYTHON`, the tests against the real helper are skipped.
