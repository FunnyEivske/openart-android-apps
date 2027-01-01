package com.openart.shell

/**
 * Conflict-free tablet quick-bar, Lenovo Tab Pen Plus palm-rejection,
 * sticky-modifier, and passive multi-finger tap controller injected into all
 * 16 ArtCraft Android studio WebViews.
 *
 * Design invariant:
 * - Zero synthetic WheelEvent injection and zero multi-finger interception!
 *   Each studio engine (eframe/egui + craft-libs, and VectorCraft's native
 *   pencil.rs/touch.rs) owns 100% of 2-finger pan, pinch-zoom, and rotation.
 * - Any pointer or touch whose `down`/`start` event reaches the app is
 *   GUARANTEED to deliver its matching `up`/`end`/`cancel` event so phantom
 *   stuck fingers (and accidental canvas pivoting/rotation) can never occur.
 *
 * Passive tap gestures (touch only — never suppress canvas gestures):
 * - 2-finger tap  -> Undo (Ctrl+Z)   [skipped when app handles it natively]
 * - 3-finger tap  -> Redo (Ctrl+Shift+Z) [skipped when app handles it natively]
 * - 4-finger tap  -> Toggle floating quick bar
 */
internal object TabletGesturesScript {
    const val JS: String = """
(function() {
  if (window.__openartTabletGesturesInstalled) return;
  window.__openartTabletGesturesInstalled = true;

  var BAR_COLLAPSED_KEY = 'openart_tablet_bar_collapsed';
  var PEN_ONLY_KEY = 'openart_pen_only_mode';

  var activeTouches = new Map();
  var blockedPointerIds = new Set();
  var blockedTouchIds = new Set();
  var gestureMaxFingers = 0;
  var gestureStartTime = 0;
  var gestureMoved = false;
  var gestureHadPen = false;
  var lastPenTs = 0;
  var hudTimer = null;

  var sticky = { shift: false, ctrl: false, alt: false };
  var penOnlyMode = false;
  var barCollapsed = false;
  try {
    penOnlyMode = localStorage.getItem(PEN_ONLY_KEY) === 'true';
    barCollapsed = localStorage.getItem(BAR_COLLAPSED_KEY) === 'true';
  } catch (e) {}

  function hasNativePenEngine() {
    // VectorCraft ships its own capture-phase pencil.rs + touch.rs handling pen pressure,
    // eraser end, hover, palm rejection, 2-finger pan/zoom/rotate, and 2/3-finger Undo/Redo.
    return Boolean(document.getElementById('vectorcraft_canvas'));
  }

  function haptic() {
    try {
      if (window.OpenArtStudio && typeof window.OpenArtStudio.hapticTick === 'function') {
        window.OpenArtStudio.hapticTick();
      }
    } catch (e) {}
  }

  function isOwnUi(target) {
    if (!target || !target.closest) return false;
    return Boolean(target.closest('#openart-tablet-bar') || target.closest('#openart-gesture-hud'));
  }

  function isTextInput(el) {
    if (!el || !el.tagName) return false;
    var tag = el.tagName.toUpperCase();
    return tag === 'INPUT' || tag === 'TEXTAREA' || el.isContentEditable;
  }

  function getCanvas() {
    return document.querySelector('canvas');
  }

  function ensureHud() {
    var el = document.getElementById('openart-gesture-hud');
    if (el) return el;
    el = document.createElement('div');
    el.id = 'openart-gesture-hud';
    el.style.cssText = [
      'position:fixed',
      'top:18px',
      'left:50%',
      'transform:translateX(-50%) translateY(-6px)',
      'background:rgba(15,16,20,0.88)',
      'color:#f1f3f8',
      'border:1px solid rgba(255,255,255,0.14)',
      'padding:7px 16px',
      'border-radius:9999px',
      'font:600 13px/1.2 system-ui,-apple-system,sans-serif',
      'letter-spacing:0.01em',
      'pointer-events:none',
      'z-index:2147483647',
      'opacity:0',
      'transition:opacity 0.14s ease,transform 0.14s ease',
      'backdrop-filter:blur(10px)',
      'box-shadow:0 8px 24px rgba(0,0,0,0.45)'
    ].join(';');
    (document.body || document.documentElement).appendChild(el);
    return el;
  }

  function showHud(label) {
    var el = ensureHud();
    el.textContent = label;
    el.style.opacity = '1';
    el.style.transform = 'translateX(-50%) translateY(0)';
    if (hudTimer) clearTimeout(hudTimer);
    hudTimer = setTimeout(function() {
      el.style.opacity = '0';
      el.style.transform = 'translateX(-50%) translateY(-6px)';
    }, 750);
  }

  function sendKey(type, key, code, mods) {
    var opts = {
      key: key,
      code: code,
      bubbles: true,
      cancelable: true,
      ctrlKey: Boolean(mods && mods.ctrl),
      shiftKey: Boolean(mods && mods.shift),
      altKey: Boolean(mods && mods.alt),
      metaKey: false
    };
    var canvas = getCanvas();
    var target = (!isTextInput(document.activeElement) && document.activeElement && document.activeElement !== document.body)
      ? document.activeElement
      : (canvas || document.body || window);
    // Dispatch ONCE: bubbles:true already delivers the event up to window.
    try { target.dispatchEvent(new KeyboardEvent(type, opts)); } catch (e) {}
  }

  function sendShortcut(key, code, mods) {
    var canvas = getCanvas();
    if (canvas && !isTextInput(document.activeElement)) {
      try { canvas.focus({ preventScroll: true }); } catch (e) {}
    }
    sendKey('keydown', key, code, mods);
    setTimeout(function() {
      sendKey('keyup', key, code, mods);
    }, 18);
  }

  function suppress(e) {
    if (e.cancelable) {
      try { e.preventDefault(); } catch (err) {}
    }
    try { e.stopImmediatePropagation(); } catch (err) {}
  }

  function onPointerDown(e) {
    if (isOwnUi(e.target)) return;

    if (e.pointerType === 'pen') {
      lastPenTs = performance.now();
      gestureHadPen = true;
      return;
    }
    if (e.pointerType !== 'touch') return;

    if (activeTouches.size === 0) {
      gestureMaxFingers = 0;
      gestureStartTime = performance.now();
      gestureMoved = false;
      gestureHadPen = false;
    }

    activeTouches.set(e.pointerId, {
      startX: e.clientX,
      startY: e.clientY
    });
    if (activeTouches.size > gestureMaxFingers) {
      gestureMaxFingers = activeTouches.size;
    }

    // Never intercept ANY pointer on studios with their own native pen/touch engine (e.g. VectorCraft),
    // and NEVER intercept multi-finger (2+) gestures on any studio.
    if (hasNativePenEngine() || activeTouches.size >= 2) {
      return;
    }

    // Single-finger palm rejection / Pen-Only canvas guard for studios without pencil.rs.
    var onCanvas = Boolean(e.target && e.target.tagName === 'CANVAS');
    if (onCanvas) {
      var isPalmSize = e.width > 42 || e.height > 42;
      var nearPen = (performance.now() - lastPenTs) < 300;
      if (isPalmSize || nearPen || penOnlyMode) {
        blockedPointerIds.add(e.pointerId);
        suppress(e);
      }
    }
  }

  function onPointerMove(e) {
    if (isOwnUi(e.target)) return;

    if (e.pointerType === 'pen') {
      lastPenTs = performance.now();
      return;
    }
    if (e.pointerType !== 'touch') return;

    var tracked = activeTouches.get(e.pointerId);
    if (tracked) {
      var moved = Math.hypot(e.clientX - tracked.startX, e.clientY - tracked.startY);
      if (moved > 14) {
        gestureMoved = true;
      }
    }

    // Only suppress pointers whose pointerdown we originally blocked.
    if (blockedPointerIds.has(e.pointerId)) {
      suppress(e);
    }
  }

  function onPointerEnd(e) {
    if (e.pointerType === 'pen') {
      lastPenTs = performance.now();
      return;
    }
    if (e.pointerType !== 'touch') return;

    var wasBlocked = blockedPointerIds.delete(e.pointerId);
    activeTouches.delete(e.pointerId);

    // Golden invariant: if pointerdown reached the app, pointerup/cancel MUST reach it too.
    if (wasBlocked) {
      suppress(e);
    }

    if (activeTouches.size === 0) {
      var elapsed = performance.now() - gestureStartTime;
      if (!gestureMoved && !gestureHadPen && elapsed < 280) {
        if (gestureMaxFingers === 4) {
          setBarCollapsed(!barCollapsed);
          showHud(barCollapsed ? 'Bar Hidden' : 'Bar Shown');
          haptic();
        } else if (!hasNativePenEngine()) {
          if (gestureMaxFingers === 2) {
            sendShortcut('z', 'KeyZ', { ctrl: true });
            showHud('\u21B6 Undo');
            haptic();
          } else if (gestureMaxFingers === 3) {
            sendShortcut('Z', 'KeyZ', { ctrl: true, shift: true });
            showHud('\u21B7 Redo');
            haptic();
          }
        }
      }
      gestureMaxFingers = 0;
      gestureMoved = false;
      gestureHadPen = false;
    }
  }

  // Matching DOM touch guard ONLY for single-finger palm / Pen-Only blocking on non-VectorCraft apps.
  function onTouchStart(e) {
    if (isOwnUi(e.target) || hasNativePenEngine()) return;
    if (!e.touches || e.touches.length !== 1) return;
    var onCanvas = Boolean(e.target && e.target.tagName === 'CANVAS');
    if (!onCanvas) return;
    var nearPen = (performance.now() - lastPenTs) < 300;
    if (penOnlyMode || nearPen) {
      var changed = e.changedTouches || [];
      for (var i = 0; i < changed.length; i++) {
        blockedTouchIds.add(changed[i].identifier);
      }
      suppress(e);
    }
  }

  function onTouchMove(e) {
    if (blockedTouchIds.size === 0) return;
    var changed = e.changedTouches || [];
    for (var i = 0; i < changed.length; i++) {
      if (blockedTouchIds.has(changed[i].identifier)) {
        suppress(e);
        return;
      }
    }
  }

  function onTouchEnd(e) {
    if (blockedTouchIds.size === 0) return;
    var shouldSuppress = false;
    var changed = e.changedTouches || [];
    for (var i = 0; i < changed.length; i++) {
      if (blockedTouchIds.delete(changed[i].identifier)) {
        shouldSuppress = true;
      }
    }
    if (shouldSuppress) {
      suppress(e);
    }
  }

  window.addEventListener('pointerdown', onPointerDown, { capture: true, passive: false });
  window.addEventListener('pointermove', onPointerMove, { capture: true, passive: false });
  window.addEventListener('pointerup', onPointerEnd, { capture: true, passive: false });
  window.addEventListener('pointercancel', onPointerEnd, { capture: true, passive: false });
  window.addEventListener('touchstart', onTouchStart, { capture: true, passive: false });
  window.addEventListener('touchmove', onTouchMove, { capture: true, passive: false });
  window.addEventListener('touchend', onTouchEnd, { capture: true, passive: false });
  window.addEventListener('touchcancel', onTouchEnd, { capture: true, passive: false });

  // Floating collapsible quick-action pill (bottom-left)
  var barButtons = {};
  var barContainer = null;

  function makeBtn(label, title, onTap) {
    var b = document.createElement('button');
    b.type = 'button';
    b.textContent = label;
    b.title = title;
    b.style.cssText = [
      'height:36px',
      'min-width:36px',
      'padding:0 10px',
      'border:none',
      'border-radius:10px',
      'background:transparent',
      'color:#e5e7eb',
      'font:600 13px/1 system-ui,-apple-system,sans-serif',
      'display:inline-flex',
      'align-items:center',
      'justify-content:center',
      'cursor:pointer',
      'touch-action:manipulation',
      'transition:background 0.12s ease,color 0.12s ease'
    ].join(';');
    var stop = function(ev) { ev.stopPropagation(); };
    b.addEventListener('pointerdown', stop);
    b.addEventListener('pointerup', stop);
    b.addEventListener('pointermove', stop);
    b.addEventListener('click', function(ev) {
      ev.preventDefault();
      ev.stopPropagation();
      haptic();
      onTap();
    });
    return b;
  }

  function updateBtnState(btn, active) {
    if (!btn) return;
    if (active) {
      btn.style.background = '#6366f1';
      btn.style.color = '#ffffff';
    } else {
      btn.style.background = 'transparent';
      btn.style.color = '#e5e7eb';
    }
  }

  function toggleSticky(name, key, code, label) {
    sticky[name] = !sticky[name];
    updateBtnState(barButtons[name], sticky[name]);
    sendKey(sticky[name] ? 'keydown' : 'keyup', key, code, sticky);
    showHud(label + ': ' + (sticky[name] ? 'ON' : 'OFF'));
  }

  function setBarCollapsed(next) {
    barCollapsed = next;
    try { localStorage.setItem(BAR_COLLAPSED_KEY, next ? 'true' : 'false'); } catch (e) {}
    if (!barContainer) return;
    var items = barContainer.querySelectorAll('[data-openart-item="1"]');
    for (var i = 0; i < items.length; i++) {
      items[i].style.display = next ? 'none' : 'inline-flex';
    }
    if (barButtons.collapse) {
      barButtons.collapse.textContent = next ? '\u203A' : '\u2039';
      barButtons.collapse.title = next ? 'Show tablet controls' : 'Hide tablet controls';
    }
  }

  function mountBar() {
    if (document.getElementById('openart-tablet-bar')) return;
    var bar = document.createElement('div');
    bar.id = 'openart-tablet-bar';
    bar.style.cssText = [
      'position:fixed',
      'left:12px',
      'bottom:12px',
      'z-index:2147483646',
      'display:inline-flex',
      'align-items:center',
      'gap:2px',
      'padding:4px',
      'border-radius:14px',
      'background:rgba(20,22,29,0.82)',
      'border:1px solid rgba(255,255,255,0.12)',
      'backdrop-filter:blur(12px)',
      'box-shadow:0 8px 24px rgba(0,0,0,0.42)',
      'user-select:none',
      '-webkit-user-select:none',
      'touch-action:none'
    ].join(';');
    bar.addEventListener('pointerdown', function(ev) { ev.stopPropagation(); });
    bar.addEventListener('pointermove', function(ev) { ev.stopPropagation(); });
    bar.addEventListener('pointerup', function(ev) { ev.stopPropagation(); });

    barButtons.undo = makeBtn('\u21B6', 'Undo (2-finger tap)', function() {
      sendShortcut('z', 'KeyZ', { ctrl: true });
      showHud('\u21B6 Undo');
    });
    barButtons.redo = makeBtn('\u21B7', 'Redo (3-finger tap)', function() {
      sendShortcut('Z', 'KeyZ', { ctrl: true, shift: true });
      showHud('\u21B7 Redo');
    });
    barButtons.shift = makeBtn('\u21E7', 'Sticky Shift', function() {
      toggleSticky('shift', 'Shift', 'ShiftLeft', 'Shift');
    });
    barButtons.ctrl = makeBtn('Ctrl', 'Sticky Ctrl', function() {
      toggleSticky('ctrl', 'Control', 'ControlLeft', 'Ctrl');
    });
    barButtons.alt = makeBtn('Alt', 'Sticky Alt', function() {
      toggleSticky('alt', 'Alt', 'AltLeft', 'Alt');
    });
    barButtons.penOnly = makeBtn('\u270E', 'Pen-Only Canvas', function() {
      if (hasNativePenEngine()) {
        showHud('\u270E Native Pen Mode');
        return;
      }
      penOnlyMode = !penOnlyMode;
      try { localStorage.setItem(PEN_ONLY_KEY, penOnlyMode ? 'true' : 'false'); } catch (e) {}
      updateBtnState(barButtons.penOnly, penOnlyMode);
      showHud('\u270E Pen-Only: ' + (penOnlyMode ? 'ON' : 'OFF'));
    });
    barButtons.fit = makeBtn('\u2922', 'Fit View', function() {
      sendShortcut('0', 'Digit0', { ctrl: true });
      showHud('\u2922 Fit View');
    });
    barButtons.collapse = makeBtn('\u2039', 'Toggle tablet controls', function() {
      setBarCollapsed(!barCollapsed);
    });

    var order = ['undo', 'redo', 'shift', 'ctrl', 'alt', 'penOnly', 'fit'];
    for (var i = 0; i < order.length; i++) {
      var btn = barButtons[order[i]];
      btn.setAttribute('data-openart-item', '1');
      bar.appendChild(btn);
    }
    bar.appendChild(barButtons.collapse);

    updateBtnState(barButtons.penOnly, !hasNativePenEngine() && penOnlyMode);
    barContainer = bar;
    (document.body || document.documentElement).appendChild(bar);
    setBarCollapsed(barCollapsed);
  }

  if (document.body) {
    mountBar();
  } else {
    document.addEventListener('DOMContentLoaded', mountBar, { once: true });
  }
})();
"""
}
