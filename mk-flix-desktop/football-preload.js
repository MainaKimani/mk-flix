// Preload for the Football mini app's view (football.js): the Blendy Sports
// UI, as window.blendy with a `host` (see the UI's src/types/blendy.d.ts).
// No update calls: Blendy Play's own updater covers the app. The player
// webview gets no preload (football.js strips it).
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('blendy', {
  appReady: () => ipcRenderer.send('football:app-ready'),
  reloadApp: () => ipcRenderer.send('football:reload'),
  version: () => ipcRenderer.sendSync('football:version'),
  host: {
    // The main process's answer, the same one that lets Movies play.
    isSubscribed: () => Promise.resolve(ipcRenderer.sendSync('football:is-subscribed') === true),
    openPaywall: (matchId) => ipcRenderer.send('football:open-paywall', String(matchId || '')),
    openHome: () => ipcRenderer.send('football:open-home'),
    openMovies: () => ipcRenderer.send('football:open-movies'),
  },
});
