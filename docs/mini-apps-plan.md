# Mini apps: Football and Movies in one Blendy Play

Blendy Play becomes one app with two mini apps inside it:

- **Movies and shows**: today's Blendy Play (cinejoy.pk, wrapped).
- **Football matches**: today's Blendy Sports (camel1.tv, our own UI).

A customer installs one app, signs in once and pays one subscription that
unlocks both. A home screen lets them pick a mini app; after that, the app
reopens whichever one they used last, and they can switch or go back home at
any time.

Status: planned, decisions confirmed. Not built yet. Target: Blendy Play 1.8.0.

## Decisions

| Question | Decision |
|---|---|
| Subscription | One subscription unlocks both mini apps. Plans, prices, payments, reminders and referrals stay as they are |
| Where the app opens | The mini app used last. The home screen shows the first time (nothing used yet) and whenever the user asks for it |
| Switching | Always one step away from inside each mini app: switch straight to the other mini app, or go to the home screen (see "Switching") |
| Browse without subscribing | Leads to the home screen. Either mini app can then be browsed, but nothing plays: no films or episodes in Movies, no streams in Football. Trying to play opens the paywall, as Movies does today |
| Accounts and backend | Football uses Blendy Play's backend (`mk-flix-be`) and account. Blendy Sports gets no backend of its own |
| Code | Blendy Sports keeps its own repo (`~/dev/blendy-sports`). Blendy Play's build takes Sports' built UI from there |
| Standalone Blendy Sports | Never released to customers, so it is simply dropped: no farewell update, no migration. Its repo stays as the source of the Football UI |
| Browser extension | Unchanged: Movies only, because it runs on cinejoy.pk |

## What the user sees

**Launch.**

| Who | Where they land |
|---|---|
| Signed out | Welcome / sign-in, as today. After signing in, the rules below |
| Subscribed, a mini app used before | That mini app, straight away (after the "ends soon" reminder if it's due) |
| Subscribed, first time | The home screen |
| Not subscribed | The paywall or the one-tap renew screen, as today. "Browse without subscribing" leads to the home screen |
| Just paid | The subscription page, as today. Its main button continues to the last mini app, or the home screen if there is none |

**Home screen.** Two large choices, the Blendy Play logo above them, and the
account controls the gate already has (My Subscription, Sign out). On TV the
first choice is focused, and Left/Right moves between them.

```
            [logo]  Blendy Play

   +--------------------+  +--------------------+
   |                    |  |                    |
   |  Football matches  |  |  Movies and shows  |
   |  Live and upcoming |  |  Films and series  |
   |                    |  |                    |
   +--------------------+  +--------------------+
        Last opened

     My Subscription            Sign out
```

- "Last opened" sits under the mini app used last, so the screen also
  answers "where was I?".
- While not subscribed, a line above the choices says what browsing allows:
  "You can look around both. Subscribe to watch." with a Subscribe button
  that opens the paywall.
- Phones: the two choices stack. Wide screens and TV: side by side.

**Switching.** Every mini app has a way to reach the other mini app and the
home screen, in the places that mini app already uses for navigation:

| Mini app | Where |
|---|---|
| Movies and shows | `mkflix-menu.js` already adds "My Subscription" to cinejoy's Settings submenu and its floating bottom bar. It adds "Football matches" (switch) and "Home" next to it. Never cinejoy's main nav, as now |
| Football matches | The left rail gets "Movies and shows" (switch) near the bottom, and the rail's logo opens the home screen |
| Both | Back (Android, TV remote, Esc on desktop) at the mini app's own root opens the home screen. Back on the home screen exits the app, as Back at the root does today |

Switching saves the new choice as "last opened". So does picking a mini app
on the home screen. Going to the home screen without picking anything
leaves it as it was.

**Browsing without a subscription.**

- Movies: as today. `mkflix-enforcer.js` blocks `/watch/` pages and opens the
  paywall, and `mkflix-lock.js` puts a padlock on each poster.
- Football: Home, leagues, fixtures, match pages, key moments, stats and
  players all work. The stream buttons on a match page show a padlock, and
  choosing one, or the match card's play action, opens the paywall instead
  of the player. Live scores keep updating.
- After paying from a blocked play, the user lands back in that mini app.
  For Football, on the match they tried to play.

## How it fits the current system

**Blendy Play today.** Both apps open on the gate, `mkflix-account.html`.
`checkAccess(mode)` checks `/me/subscription`, then either shows the paywall,
the renew screen, the "ends soon" reminder, or calls `enterSite()`, which
first runs the CineJoy account step (`syncCinejoy()`) and then sends the
window or WebView to cinejoy.pk. `window.MKFlixNative` is the native bridge,
and the authoritative subscription check lives behind it
(`MKFlixNative.isSubscribed()`), so a page can't fake a subscription.

**Blendy Sports today.** A Vite/React UI (`blendy-sports-desktop/src`) on
camel1.tv's public API. Desktop: an Electron window with `webviewTag: true`
and `preload.cjs` (`window.blendy`), the stream in a locked-down `<webview>`
on the `persist:source` partition. Android: `MainActivity` with the UI in
one WebView and the player in a second native WebView under it
(`window.BlendyAndroid`); `sync-web.sh` builds the UI and copies it into the
APK. `src/platform.ts` hides the difference from the UI. Both have their own
updater, splash, signing key and release channel.

## Design

### Gate (`mkflix-account.html`, both copies byte-identical)

- New `home` view: the screen above.
- `enterSite()` becomes `openMiniApp(name)`: `"movies"` runs `syncCinejoy()`
  then goes to cinejoy.pk as today; `"football"` asks the native side to open
  Football. The CineJoy account step only runs for Movies.
- "Last opened" is stored by the gate in `localStorage` (`blendy.lastMiniApp`),
  next to the session it already keeps there. The gate is its only writer:
  switching from inside a mini app goes through the gate with the target in
  the hash (`#open=football`, `#home`), so the choice is saved in one place.
- Launch rules from the table above replace `enterSite()` in `checkAccess`.
  "Browse without subscribing" shows `home` instead of going to cinejoy.pk.
- The subscription page's "Continue" (after paying) opens the last mini app.
  A paywall opened from a blocked Football play carries the match in the
  hash (`#paywall&return=football:<matchId>`) so the user returns to it.

### Desktop (`mk-flix-desktop`, Electron 45)

Movies and Football need different web preferences: Football needs
`webviewTag` and Sports' preload, and cinejoy.pk must never get `webviewTag`
(a third-party page that can create `<webview>`s could load anything with
its own preferences). So they never share a web contents:

- The main window becomes a `BaseWindow` with one `WebContentsView` at a time:
  the gate/Movies view (today's preferences and `preload.js`), or the
  Football view (`webviewTag: true`, Sports' preload adapted).
- Switching destroys the old view and creates the new one, so a closing
  Football view also stops its stream. The window, its size, fullscreen
  state, splash, updater and crash recovery stay with the window.
- Football's UI is loaded from Sports' built `dist/`, copied into the app at
  build time (an `extraResources` folder), not served from the network.
- Sports' blocked-host list and the `persist:source` partition come along
  unchanged; cinejoy's ad blocking stays on cinejoy's session only.

### Android (`mk-flix-app`, package `com.w2a.um1c`)

- New `FootballActivity`, ported from Sports' `MainActivity`: the UI WebView,
  the player WebView under it, the D-pad and remote key forwarding, TV
  overscan. Sports' updater code is not ported: Blendy Play's updater covers
  the whole app.
- Sports' web build is copied into `assets/football/` by a script like
  `sync-web.sh`, run as part of Blendy Play's build.
- The gate opens it with an intent. Back at Football's root, or "Home" in the
  rail, finishes the activity and the gate shows `home`. "Movies and shows"
  finishes it with `#open=movies`.
- Football has its own activity because its two WebViews would add work to
  the Movies WebView, which already stutters on some TCL TVs. Movies'
  activity is unchanged.

### Football UI (`blendy-sports` repo)

- `platform.ts` gains an "embedded in Blendy Play" mode, set by the host
  bridge. In it, the UI skips its own splash and update dialog, shows the
  "Movies and shows" and home controls in the rail, and reads the
  subscription from the host.
- Subscription: the host bridge exposes `isSubscribed()` (desktop: over IPC
  to Blendy Play's main process; Android: the same `SharedPreferences` cache
  `MkFlixBridge` uses). The UI never calls the backend for this itself, so
  the check stays native, as it is for Movies.
- Blocked play: padlocks on stream buttons while not subscribed; choosing
  one calls the host's `openPaywall(returnTo)`.
- The standalone build (no host) can keep working for development, but it
  is never released. Its splash, updater and release scripts can go once
  Football ships in Blendy Play.

### Backend (`mk-flix-be`)

Nothing has to change for one shared subscription: `/me/subscription` already
answers for the account.

- Terms: the current wording talks about "availability of titles" on "a
  third-party platform". Publish a new Terms version covering live sports
  streams from a third-party site before Football ships. The live Terms are
  edited in the Django admin, so this needs no app build; refresh the
  offline fallback in the gate at the release.
- Device logging (added for the TCL stutter work) should also record which
  mini app was open, so TV problems can be tied to one of them. Optional.

## Build order

1. **Gate: home screen and launch rules.** `home` view, "last opened",
   browse leads home, switching via the hash. Movies only behind it at
   first: the Football choice shows "Coming soon". Testable on its own, and
   could even ship ahead.
2. **Football UI: embedded mode.** Host bridge in `platform.ts`, rail
   controls, padlocks and `openPaywall`, standalone build unchanged.
3. **Desktop host.** `BaseWindow` + views, the Football view, IPC for
   subscription, paywall and switching, packaging Sports' `dist/`.
4. **Android host.** `FootballActivity`, assets, intents and Back, TV.
5. **Switching inside Movies.** "Football matches" and "Home" in
   `mkflix-menu.js`, Back at cinejoy's root opens home.
6. **Terms and release.** New Terms version, Blendy Play 1.8.0 on all
   platforms.

## Testing

- Launch rules: each row of the launch table, on desktop, phone and TV.
- Switching: every path in the switching table, in both directions; "last
  opened" survives a restart; Back from each root opens home; Back on home
  exits.
- Browsing unsubscribed: Movies blocks `/watch/` as before; Football lists
  and match pages work, stream buttons are padlocked, choosing one opens
  the paywall; paying returns to the same match.
- Subscription honesty: a page can't unlock Football by faking the bridge
  (the check is native on both platforms).
- Desktop: cinejoy.pk's web contents has no `webviewTag`; leaving Football
  stops its audio.
- TV: D-pad on the home screen; Football's remote flow inside Blendy Play;
  Movies' playback no worse on the TCL TV than in 1.7.4.

## Still open

- Home screen copy: "Football matches" / "Movies and shows" are the working
  names. The one-line descriptions under them need confirming.
- Whether the browser extension should ever get Football (it would need its
  own pages, since it can't host Electron's `<webview>` or a second WebView).
