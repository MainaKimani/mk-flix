// Football mini app (docs/mini-apps-plan.md): Blendy Sports' UI, hosted in
// Blendy Play's window.
//
// The UI runs in its own view laid over the window, never in the window's
// own page, which shows the gate and cinejoy.pk. It needs <webview> for the
// player, and a third-party page that could create webviews could load
// anything; so only this view gets webviewTag. While Football is open the
// window's page stays on the gate underneath; leaving Football closes the
// view (which also stops its stream) and sends the gate where the user is
// going: the home screen, Movies, or the paywall.
//
// The player is the source's match page in a locked-down webview, as in the
// standalone Blendy Sports: only the source's hosts, its own session with ads
// blocked, no popups, and player.css / player-bridge.js injected so only the
// video shows. A webview is refused without a subscription, whatever the UI
// does.
//
// The UI's files come from the blendy-sports repo via sync-football.sh.

const { WebContentsView, ipcMain, session, shell } = require('electron');
const fs = require('fs');
const path = require('path');
const { pathToFileURL } = require('url');

const DIR = path.join(__dirname, 'football');
const INDEX = path.join(DIR, 'web', 'index.html');
const APP_URL = pathToFileURL(INDEX).href;
const UI_PARTITION = 'persist:football';
const SOURCE_PARTITION = 'persist:football-source';

// The source site and its mirrors; the player only loads pages from these.
const SOURCE_HOSTS = ['www.camel1.tv', 'camel1.tv', 'www.camel2.live', 'camel2.live', 'www.camel1.to', 'camel1.to'];

// A desktop Chrome user agent: Electron's names Electron, and the source
// picks its stream variant from the user agent.
const CHROME_UA =
  'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36';

const MAX_RELOADS = 2;
const CRASH_WINDOW_MS = 60 * 1000;

function readPlayerFile(name) {
  try {
    return fs.readFileSync(path.join(DIR, 'player', name), 'utf8');
  } catch (e) {
    return '';
  }
}

function hostOf(url) {
  try {
    return new URL(url).hostname.toLowerCase();
  } catch (e) {
    return '';
  }
}

const isSourceUrl = (url) => typeof url === 'string' && url.startsWith('https://') && SOURCE_HOSTS.includes(hostOf(url));

/**
 * @param {object} deps
 * @param {() => boolean} deps.isSubscribed  the main process's subscription answer
 * @param {(win, hash: string) => void} deps.loadGate  send the window's page to the gate
 * @param {(win) => void} deps.dismissSplash
 */
function setUpFootball({ isSubscribed, loadGate, dismissSplash }) {
  const playerCss = readPlayerFile('player.css');
  const playerJs = readPlayerFile('player-bridge.js');
  const blocked = readPlayerFile('blocked-hosts.txt')
    .split('\n')
    .map((l) => l.trim().toLowerCase())
    .filter((l) => l && !l.startsWith('#'));
  const isBlockedHost = (host) => blocked.some((b) => host === b || host.endsWith('.' + b));

  // The open Football view of each window.
  const views = new Map();
  // Every web contents Football owns: its view's and its player webviews'.
  // main.js leaves these to the rules here.
  const owned = new WeakSet();

  let sessionsReady = false;
  function setUpSessions() {
    if (sessionsReady) return;
    sessionsReady = true;
    const ui = session.fromPartition(UI_PARTITION);
    ui.setPermissionRequestHandler((_wc, permission, callback) => callback(permission === 'fullscreen'));
    ui.setPermissionCheckHandler((_wc, permission) => permission === 'fullscreen');

    const source = session.fromPartition(SOURCE_PARTITION);
    source.setUserAgent(CHROME_UA);
    source.webRequest.onBeforeRequest({ urls: ['*://*/*'] }, (details, callback) => {
      callback({ cancel: isBlockedHost(hostOf(details.url)) });
    });
    source.setPermissionRequestHandler((_wc, permission, callback) => {
      callback(permission === 'fullscreen' || permission === 'media');
    });
  }

  // The player webview: the source's pages only, nothing opens.
  function guardSource(contents) {
    owned.add(contents);
    contents.setWindowOpenHandler(() => ({ action: 'deny' }));
    contents.on('will-navigate', (event, url) => {
      if (!isSourceUrl(url)) event.preventDefault();
    });
    contents.on('will-redirect', (event, url) => {
      if (!isSourceUrl(url)) event.preventDefault();
    });
    contents.on('dom-ready', () => {
      if (playerCss) contents.insertCSS(playerCss).catch(() => {});
      if (playerJs) contents.executeJavaScript(playerJs).catch(() => {});
    });
  }

  function guardUi(win, contents) {
    contents.setWindowOpenHandler(({ url }) => {
      if (url.startsWith('https://')) shell.openExternal(url);
      return { action: 'deny' };
    });
    // The UI only ever shows itself; links never navigate it away.
    contents.on('will-navigate', (event, url) => {
      if (url.split('#')[0] !== APP_URL) event.preventDefault();
    });
    // A player webview: only the source's pages, in its own session, without
    // Node or a preload, and only with a subscription.
    contents.on('will-attach-webview', (event, webPreferences, params) => {
      if (!isSourceUrl(params.src) || !isSubscribed()) {
        event.preventDefault();
        return;
      }
      delete webPreferences.preload;
      webPreferences.nodeIntegration = false;
      webPreferences.contextIsolation = true;
      webPreferences.sandbox = true;
      // The user opened the player, so the stream may start with sound.
      webPreferences.autoplayPolicy = 'no-user-gesture-required';
      params.partition = SOURCE_PARTITION;
      params.allowpopups = undefined;
    });
    contents.on('did-attach-webview', (_event, guest) => guardSource(guest));
    // The player's fullscreen button fills the window's screen.
    contents.on('enter-html-full-screen', () => win.setFullScreen(true));
    contents.on('leave-html-full-screen', () => win.setFullScreen(false));
    // A crashed UI reloads; one that keeps crashing goes back to the home
    // screen rather than looping.
    let crashes = [];
    contents.on('render-process-gone', (_event, details) => {
      if (details.reason === 'clean-exit') return;
      const now = Date.now();
      crashes = crashes.filter((t) => now - t < CRASH_WINDOW_MS).concat(now);
      if (crashes.length <= MAX_RELOADS) contents.loadFile(INDEX);
      else leave(win, 'home');
    });
  }

  function open(win, matchId) {
    if (win.isDestroyed()) return;
    if (!fs.existsSync(INDEX)) {
      // A build without the Football files (sync-football.sh wasn't run).
      console.error('Football UI missing at', INDEX);
      loadGate(win, 'home');
      return;
    }
    if (views.has(win)) return;
    setUpSessions();
    const view = new WebContentsView({
      webPreferences: {
        preload: path.join(__dirname, 'football-preload.js'),
        partition: UI_PARTITION,
        contextIsolation: true,
        sandbox: true,
        webviewTag: true,
      },
    });
    view.setBackgroundColor('#000000');
    owned.add(view.webContents);
    const fit = () => {
      const [width, height] = win.getContentSize();
      view.setBounds({ x: 0, y: 0, width, height });
    };
    fit();
    win.on('resize', fit);
    views.set(win, { view, fit });
    // Under the splash, if one is up: it comes down when the UI is ready.
    win.contentView.addChildView(view, 0);
    guardUi(win, view.webContents);
    view.webContents.loadFile(INDEX, matchId ? { hash: 'match=' + encodeURIComponent(matchId) } : {});
    view.webContents.focus();
  }

  function close(win) {
    const entry = views.get(win);
    if (!entry) return;
    views.delete(win);
    if (win.isFullScreen()) win.setFullScreen(false);
    if (!win.isDestroyed()) {
      win.removeListener('resize', entry.fit);
      win.contentView.removeChildView(entry.view);
    }
    const contents = entry.view.webContents;
    if (contents && !contents.isDestroyed()) contents.close();
  }

  // Leave Football for the gate: `hash` says where to (see the gate's entry
  // modes in mkflix-account.html).
  function leave(win, hash) {
    close(win);
    if (!win.isDestroyed()) {
      loadGate(win, hash);
      win.webContents.focus();
    }
  }

  // The window whose Football view sent this message, if any.
  function senderWindow(event) {
    for (const [win, entry] of views) {
      if (event.sender === entry.view.webContents && event.senderFrame === event.sender.mainFrame) return win;
    }
    return null;
  }

  ipcMain.on('football:app-ready', (event) => {
    const win = senderWindow(event);
    if (win) dismissSplash(win);
  });
  ipcMain.on('football:reload', (event) => {
    if (senderWindow(event)) event.sender.loadFile(INDEX);
  });
  ipcMain.on('football:version', (event) => {
    event.returnValue = require('electron').app.getVersion();
  });
  ipcMain.on('football:is-subscribed', (event) => {
    event.returnValue = senderWindow(event) ? isSubscribed() : false;
  });
  ipcMain.on('football:open-paywall', (event, matchId) => {
    const win = senderWindow(event);
    if (!win) return;
    const id = String(matchId || '').replace(/[^A-Za-z0-9_-]/g, '');
    leave(win, 'paywall' + (id ? '&return=football:' + id : ''));
  });
  ipcMain.on('football:open-home', (event) => {
    const win = senderWindow(event);
    if (win) leave(win, 'home');
  });
  ipcMain.on('football:open-movies', (event) => {
    const win = senderWindow(event);
    if (win) leave(win, 'open=movies');
  });

  // Whether this build carries the Football UI (sync-football.sh was run).
  ipcMain.on('mkflix:has-football', (event) => {
    event.returnValue = fs.existsSync(INDEX);
  });

  return {
    open,
    close,
    /** True for Football's own web contents (its view and player webviews). */
    owns: (contents) => owned.has(contents),
    /** The Football view's contents if it's open in this window. */
    contentsOf: (win) => (views.has(win) ? views.get(win).view.webContents : null),
    /** For main.js's web-contents-created: a player webview is Football's. */
    guardSource,
    isSourceUrl,
  };
}

module.exports = { setUpFootball };
