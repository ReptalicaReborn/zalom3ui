# The iPhone app

`ios/` is a native SwiftUI app on the same Rust core as the Android app. It is a first version: chatting works while the
app is open, much of what the Android app can do is not there yet. It needs iOS 17 or newer.

> [!WARNING]
> Like the Android app, it is unofficial, against Zalo's terms, and may get an account locked. Use a second account if
> you can.

## Install

The IPA is **unsigned**. Apple only runs apps signed for the phone they are on, so a sideloading tool signs it with your
own Apple account while installing. A free account is enough.

1. On GitHub, open **Actions → iOS**, pick the latest green run and download `zaloo-ipa`. Unzip it to get `Zaloo.ipa`.
2. Install it with [Sideloadly](https://sideloadly.io), [AltStore](https://altstore.io) or
   [SideStore](https://sidestore.io).
3. If iOS refuses to open it: **Settings → General → VPN & Device Management → your Apple account → Trust**, and
   **Settings → Privacy & Security → Developer Mode → on**.

With a free Apple account the app stops opening after 7 days until it is signed again. AltStore and SideStore can do
that by themselves; with Sideloadly, install the IPA again over the old one. The login and the chats stay.

## What it can do

| | |
|---|---|
| Log in | QR code, like Zalo Web. **Send to another screen** is for when Zalo runs on this same phone: Zalo only accepts a live scan |
| Chat list | Pinned, muted and official accounts, unread and `@` badges, delivery circles, "typing…"; swipe to pin, mute or mark as read |
| Search | Chats, friends, groups and message text, without diacritics too ("duc" finds "Đức") |
| Chat | Text, replies, the six reactions, recall, delete, links, mentions, seen and delivered, "typing…", older messages |
| Shows | Photos, GIFs, stickers, videos, voice messages, files, links, official account cards, contacts, places, calls, polls |
| Offline | Saved chats open without a connection; messages written offline are sent once connected |
| Settings | Light and dark, keep recalled messages, no "seen", no "typing…" |
| Sample chats | Look around without an account. Nothing is sent |

**Not there yet:** notifications, calls, sending anything but text (photos, files, voice, stickers), voting in polls,
custom reactions, starting groups, friend requests, history sync, and most of *Settings → Extras*.

**Nothing arrives while the app is closed.** iOS suspends an app shortly after it leaves the screen, and only Zalo can
send push notifications for Zalo. Zalỏ disconnects about 15 seconds after you leave it. When you come back it asks Zalo
for what it missed, like the Android app in *While open* mode; how much Zalo replays is still unknown
([replay-test.md](replay-test.md)).

## How it is built

```
 SwiftUI screens ─► AppModel, ChatModel ─► ZaloAPI ─► CoreTransport ─┬─ RustCore ──C──► libzalo_ios.a (rust/zalo-ios)
                                                                     └─ SampleCore (made-up chats, no network)
```

| Folder | What is in it |
|---|---|
| `rust/zalo-ios` | The C functions the app calls (`include/zalo_ios.h`): start, stop, one request, and the event stream. The counterpart of `rust/zalo-android` |
| `ios/Zaloo/Core` | `RustCore` (those functions as Swift), `ZaloAPI` (one method per request), the JSON models and events |
| `ios/Zaloo/Model` | What the screens show and do, without any UI: `AppModel`, `ChatModel`, `Outbox` (messages on their way), text and attachment rules |
| `ios/Zaloo/UI`, `App` | The screens; the app's start, its files and the time in the background |
| `ios/Zaloo/Sample` | The sample chats, behind the same requests and events as the real core |

The app follows the core's event stream, as `/ws` sends it, and loads the chat list again when something changed. Its
files are in *Application Support/Zaloo*, which only the app can read and which stays out of backups: the saved session
is as good as your password.

## Build it

On a Mac with Xcode 26 and [Rust](https://rustup.rs), open `ios/Zaloo.xcodeproj`, choose your team under *Signing &
Capabilities* and run. The build phase *Build the Rust core* (`ios/Scripts/build-core.sh`) compiles the core for the
phone or the simulator.

The [iOS workflow](../.github/workflows/ios.yml) does the same on GitHub's Macs, so no Mac is needed: it runs the unit
tests (`ios/ZalooTests`) and uses the app in the simulator (`ios/ZalooUITests`), and it packs the IPA. Its artifact
`zaloo-screens` holds a picture of every screen, the logs and, from an Apple silicon Mac, a video of the whole test. To try another iPhone or iOS
version, start it by hand: **Actions → iOS → Run workflow**.
