// Adds a "My Subscription" item to cinejoy.pk's navigation, so someone who chose
// to browse without subscribing (or wants to manage their plan) can get back to
// the paywall. Shared, identical, by both apps; injected into cinejoy pages.
//
// We don't control cinejoy.pk's markup, so rather than hardcode its class names
// this clones a real menu item and relabels it, inheriting the site's styling.
// It is deliberately narrow about WHERE it adds the item: only the Settings
// submenu (the list that holds Shorts and the watch history). On wide
// screens that's under Settings; on phones it's the row in the "You" sheet.
// Items are matched by text, aria-label, title or href, so icon-only bars
// work too. It re-applies itself if the SPA redraws the menu, and gives its
// item a card icon rather than the cloned one so it reads as "subscription".
//
// Clicking it opens the MK-Flix gate (the paywall, or the account screen if
// already subscribed) through the native bridge, so it only appears in the apps.
//
// The mini app switches (docs/mini-apps-plan.md), where the app offers them:
// "Home" (Blendy Play's home screen) after My Subscription, and "Football"
// (only when this app carries Football) as a section of the site, between
// Shows and My List, in the main nav and the phone's bottom bar. Phones also
// reach the home screen with Back on the site's first page.
(function () {
  "use strict";
  if (window.__mkflixMenu) return;
  var B = window.MKFlixNative;
  if (!B || !B.openPaywall) return; // only inside the MK-Flix apps
  window.__mkflixMenu = true;

  var MARK = "mkflix-sub-item"; // a class, since there may be more than one menu
  var FOOTBALL_MARK = "mkflix-football-item";
  var CAN_HOME = typeof B.openHome === "function";
  var CAN_FOOTBALL = typeof B.switchToFootball === "function" &&
    (function () { try { return !B.hasFootball || B.hasFootball(); } catch (e) { return false; } })();
  var ITEM_SEL = 'a,button,[role="menuitem"],[role="tab"],[role="link"],li';
  var KNOWN = ["home", "movies", "shows", "my list", "search", "settings", "watch history", "shorts"];
  // Labels found in the Settings submenu but not the main nav — used to tell the
  // two apart so we never touch the main nav.
  var SETTINGS_ONLY = ["watch history", "shorts"];
  var HREF_LABELS = [
    ["watch-history", "watch history"], ["/history", "watch history"],
    ["/shorts", "shorts"], ["/settings", "settings"], ["/account", "settings"],
    ["/profile", "settings"], ["/my-list", "my list"], ["/mylist", "my list"],
    ["/watchlist", "my list"], ["/lists", "my list"], ["/movies", "movies"], ["/shows", "shows"],
    ["/series", "shows"], ["/search", "search"],
  ];

  // Icons (currentColor, so they take the menu's own colour).
  // A classic football: black pentagons on white panels, drawn in the menu's colour.
  var BALL_ICON = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" ' +
    'aria-hidden="true">' +
    '<circle cx="12" cy="12" r="10"></circle>' +
    '<path fill="currentColor" stroke-width="1" d="M12 8.7L15.14 10.98L13.94 14.67L10.06 14.67L8.86 10.98ZM12 5.3L13.7 3.98L14.59 2.34L12 2L9.41 2.34L10.3 3.98ZM18.37 9.93L20.16 11.14L21.99 11.48L21.51 8.91L20.39 6.55L19.1 7.9ZM15.94 17.42L15.34 19.49L15.58 21.34L17.88 20.09L19.77 18.29L18.09 17.49ZM8.06 17.42L5.91 17.49L4.23 18.29L6.12 20.09L8.42 21.34L8.66 19.49ZM5.63 9.93L4.9 7.9L3.61 6.55L2.49 8.91L2.01 11.48L3.84 11.14Z"></path>' +
    '<path stroke-width="1.25" d="M12 8.7L12 5.3M15.14 10.98L18.37 9.93M13.94 14.67L15.94 17.42M10.06 14.67L8.06 17.42M8.86 10.98L5.63 9.93"></path>' + '</svg>';
  var HOME_ICON = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" ' +
    'stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' +
    '<rect x="3" y="3" width="7" height="7" rx="1.5"></rect><rect x="14" y="3" width="7" height="7" rx="1.5"></rect>' +
    '<rect x="3" y="14" width="7" height="7" rx="1.5"></rect><rect x="14" y="14" width="7" height="7" rx="1.5"></rect></svg>';
  // A card icon for My Subscription.
  var ICON = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" ' +
    'stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' +
    '<rect x="2" y="5" width="20" height="14" rx="2"></rect>' +
    '<line x1="2" y1="10" x2="22" y2="10"></line></svg>';

  function norm(s) { return (s || "").replace(/\s+/g, " ").trim().toLowerCase(); }

  function labelOf(el) {
    var t = norm(el.textContent);
    if (t) return t;
    if (el.getAttribute) {
      var a = norm(el.getAttribute("aria-label")) || norm(el.getAttribute("title"));
      if (a) return a;
    }
    var href = el.getAttribute && el.getAttribute("href");
    if (!href && el.querySelector) {
      var inner = el.querySelector("a[href]");
      if (inner) href = inner.getAttribute("href");
    }
    href = (href || "").toLowerCase();
    for (var i = 0; i < HREF_LABELS.length; i++) {
      if (href.indexOf(HREF_LABELS[i][0]) >= 0) return HREF_LABELS[i][1];
    }
    return "";
  }

  // The repeating item unit: climb while the parent wraps only this one child,
  // so we clone the whole <li> (or equivalent), not just the inner <a>.
  function unitOf(node) {
    var u = node;
    while (u.parentElement && u.parentElement.childElementCount === 1) u = u.parentElement;
    return u;
  }

  function relabel(root, to) {
    var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
    var first = true, node;
    while ((node = walker.nextNode())) {
      if (node.nodeValue && node.nodeValue.trim()) {
        node.nodeValue = first ? to : "";
        first = false;
      }
    }
    // When the item had no text (an icon-only bar) we leave it icon-only.
  }

  // Swap the cloned item's icon for ours, keeping the original's classes and
  // size so it lines up with its neighbours. Where the item has none (the
  // wide nav shows text, with an icon only on the current page), ours is
  // added only when `addIfMissing`.
  function setIcon(pay, icon, addIfMissing) {
    var existing = pay.querySelector('svg,img,i,[class*="icon"],[class*="Icon"]');
    var holder = document.createElement("span");
    holder.innerHTML = icon;
    var svg = holder.firstChild;
    if (existing) {
      var cls = existing.getAttribute && existing.getAttribute("class");
      if (cls) svg.setAttribute("class", cls);
      if (existing.getAttribute) {
        if (existing.getAttribute("width")) svg.setAttribute("width", existing.getAttribute("width"));
        if (existing.getAttribute("height")) svg.setAttribute("height", existing.getAttribute("height"));
      }
      if (existing.style && existing.style.cssText) svg.style.cssText = existing.style.cssText;
      existing.replaceWith(svg);
    } else if (addIfMissing) {
      svg.setAttribute("width", "22");
      svg.setAttribute("height", "22");
      pay.insertBefore(svg, pay.firstChild);
    }
  }

  // A copy of one of the site's own menu items, relabelled, with our icon
  // and click. `mark` tells our items apart (and from the site's).
  function buildFrom(unit, label, icon, onClick, mark) {
    var pay = unit.cloneNode(true);
    if (pay.removeAttribute) pay.removeAttribute("id");
    pay.classList.add(mark || MARK);
    setIcon(pay, icon, !mark);
    // Never look like the page the user is on: the copied item may be Shows.
    if (pay.removeAttribute) pay.removeAttribute("aria-current");
    var current = pay.querySelectorAll ? pay.querySelectorAll("[aria-current]") : [];
    for (var c = 0; c < current.length; c++) current[c].removeAttribute("aria-current");
    relabel(pay, label);
    if (pay.setAttribute) {
      pay.setAttribute("aria-label", label);
      pay.setAttribute("title", label);
    }
    if (pay.removeAttribute) pay.removeAttribute("href");
    var links = pay.querySelectorAll ? pay.querySelectorAll("a[href]") : [];
    for (var i = 0; i < links.length; i++) links[i].removeAttribute("href");
    // Without an href a link takes no focus, so the TV remote (mkflix-tv.js)
    // and the keyboard would skip it: make it a focusable button instead.
    pay.setAttribute("role", "button");
    pay.setAttribute("tabindex", "0");
    pay.addEventListener("keydown", function (e) {
      if (e.key === "Enter" || e.key === " ") { e.preventDefault(); pay.click(); }
    });
    pay.style.cursor = "pointer";
    pay.addEventListener("click", function (e) {
      e.preventDefault();
      e.stopPropagation();
      try { onClick(); } catch (_) {}
    }, true);
    return pay;
  }

  // openSubscription opens the gate on the subscription page; openPaywall
  // would send a subscriber straight back to the site.
  function openSubscription() {
    if (B.openSubscription) B.openSubscription();
    else B.openPaywall();
  }

  function addTo(list, items) {
    if (list.querySelector("." + MARK)) return;
    var settingsUnit = items["settings"];
    var template = settingsUnit || items[Object.keys(items)[0]];
    var added = [buildFrom(template, "My Subscription", ICON, openSubscription)];
    if (CAN_HOME) added.push(buildFrom(template, "Home", HOME_ICON, function () { B.openHome(); }));
    var after = null;
    if (settingsUnit && settingsUnit.parentElement === list) {
      after = settingsUnit; // Settings, My Subscription, ...
    } else {
      for (var key in items) if (items[key].parentElement === list) after = items[key];
    }
    for (var i = 0; i < added.length; i++) {
      if (after) list.insertBefore(added[i], after.nextSibling);
      else list.appendChild(added[i]);
      after = added[i];
    }
  }

  function onSection(unit) {
    var a = unit.matches && unit.matches("a[href]") ? unit : unit.querySelector && unit.querySelector("a[href]");
    var href = a && a.getAttribute("href");
    return !!href && href !== "/" && location.pathname.indexOf(href) === 0;
  }

  function addFootball(list, items) {
    var shows = items["shows"], myList = items["my list"];
    if (!shows || !myList || shows.parentElement !== list || myList.parentElement !== list) return;
    if (list.querySelector("." + FOOTBALL_MARK)) return;
    // Copy a section the user isn't on, so ours doesn't look selected (a
    // copy keeps the classes it had; the site only restyles its own items).
    var template = onSection(shows) ? myList : shows;
    var item = buildFrom(template, "Football", BALL_ICON, function () { B.switchToFootball(); }, FOOTBALL_MARK);
    list.insertBefore(item, shows.nextSibling);
  }

  function inject() {
    // Group every known nav item by the list that holds it.
    var nodes = document.querySelectorAll(ITEM_SEL);
    var lists = [];
    for (var i = 0; i < nodes.length; i++) {
      var n = nodes[i];
      if (n.closest && n.closest("." + MARK + ",." + FOOTBALL_MARK)) continue;
      var label = labelOf(n);
      if (KNOWN.indexOf(label) < 0) continue;
      var list = unitOf(n).parentElement;
      if (!list) continue;
      var entry = null;
      for (var j = 0; j < lists.length; j++) { if (lists[j].list === list) { entry = lists[j]; break; } }
      if (!entry) { entry = { list: list, items: {} }; lists.push(entry); }
      if (!entry.items[label]) entry.items[label] = unitOf(n);
    }

    for (var k = 0; k < lists.length; k++) {
      var e = lists[k];
      if (Object.keys(e.items).length < 2) continue; // be sure it's a menu
      // Football: any list with Shows followed by My List (the main nav, the
      // bottom bar), copying Shows so it looks like a section of the site.
      if (CAN_FOOTBALL) addFootball(e.list, e.items);
      // The rest only in the Settings submenu (holds Shorts/history).
      if (!SETTINGS_ONLY.some(function (l) { return e.items[l]; })) continue;
      addTo(e.list, e.items);
    }
  }

  var scheduled = false;
  function schedule() {
    if (scheduled) return;
    scheduled = true;
    (window.requestAnimationFrame || window.setTimeout)(function () {
      scheduled = false;
      inject();
    }, 0);
  }

  inject();
  new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
})();
