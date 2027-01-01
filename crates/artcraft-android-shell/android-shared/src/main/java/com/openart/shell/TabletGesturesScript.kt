package com.openart.shell

/**
 * Universal tablet gesture, Lenovo Tab Pen Plus palm-rejection, sticky-modifier,
 * and collapsible floating quick-bar controller injected into all 16 ArtCraft
 * Android studio WebViews.
 *
 * Gestures (touch only — never triggered by stylus):
 * - 2-finger tap  -> Undo (Ctrl+Z)
 * - 3-finger tap  -> Redo (Ctrl+Shift+Z)
 * - 4-finger tap  -> Toggle floating quick bar
 * - 2-finger pinch -> Smooth zoom (Ctrl+Wheel)
 * - 2-finger drag  -> Smooth canvas pan (Wheel)
 */
internal object TabletGesturesScript {
    const val JS: String = """
(function() {
  if (window.__openartTabletGesturesInstalled) return;
  window.__openartTabletGesturesInstalled = true;

  var BAR_COLLAPSED_KEY = 'openart_tablet_bar_collapsed';
  var PEN_ONLY_KEY = 'openart_pen_only_mode';

  var activeTouches = new Map();
  var gestureMaxFingers = 0;
  var gestureStartTime = 0;
  var gestureMoved = false;
  var gestureConsumed = false;
  var lastTwoCenter = null;
  var lastTwoDist = null;
  var lastPenTs = 0;
  var hudTimer = null;

  var sticky = { shift: false, ctrl: false, alt: false };
  var penOnlyMode = false;
  var barCollapsed = false;
  try {
    penOnlyMode = localStorage.getItem(PEN_ONLY_KEY) === 'true';
    barCollapsed = localStorage.getItem(BAR_COLLAPSED_KEY) === 'true';
  } catch (e) {}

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
      : (canvas || document.body || document);
    try { target.dispatchEvent(new KeyboardEvent(type, opts)); } catch (e) {}
    try { window.dispatchEvent(new KeyboardEvent(type, opts)); } catch (e) {}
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

  function dispatchWheel(x, y, deltaX, deltaY, ctrlKey) {
    var target = getCanvas() || document.elementFromPoint(x, y) || document.body;
    if (!target) return;
    try {
      target.dispatchEvent(new WheelEvent('wheel', {
        clientX: x,
        clientY: y,
        deltaX: deltaX,
        deltaY: deltaY,
        deltaMode: 0,
        ctrlKey: Boolean(ctrlKey),
        bubbles: true,
        cancelable: true
      }));
    } catch (e) {}
  }

  function suppress(e) {
    try { e.preventDefault(); } catch (err) {}
    try { e.stopImmediatePropagation(); } catch (err) {}
  }

  function updateTwoFingerMetrics() {
    if (activeTouches.size !== 2) {
      lastTwoCenter = null;
      lastTwoDist = null;
      return;
    }
    var iter = activeTouches.values();
    var a = iter.next().value;
    var b = iter.next().value;
    var cx = (a.x + b.x) / 2;
    var cy = (a.y + b.y) / 2;
    var dist = Math.hypot(b.x - a.x, b.y - a.y);

    if (lastTwoCenter && lastTwoDist !== null) {
      var dx = cx - lastTwoCenter.x;
      var dy = cy - lastTwoCenter.y;
      var distDelta = dist - lastTwoDist;
      if (Math.hypot(dx, dy) > 1.2) {
        dispatchWheel(cx, cy, -dx * 1.15, -dy * 1.15, false);
      }
      if (Math.abs(distDelta) > 1.5) {
        dispatchWheel(cx, cy, 0, -distDelta * 2.2, true);
      }
    }
    lastTwoCenter = { x: cx, y: cy };
    lastTwoDist = dist;
  }

  function onPointerDown(e) {
    if (isOwnUi(e.target)) return;

    if (e.pointerType === 'pen') {
      lastPenTs = performance.now();
      return;
    }
    if (e.pointerType !== 'touch') return;

    if (activeTouches.size === 0) {
      gestureMaxFingers = 0;
      gestureStartTime = performance.now();
      gestureMoved = false;
      gestureConsumed = false;
      lastTwoCenter = null;
      lastTwoDist = null;
    }

    activeTouches.set(e.pointerId, {
      startX: e.clientX,
      startY: e.clientY,
      x: e.clientX,
      y: e.clientY
    });
    if (activeTouches.size > gestureMaxFingers) {
      gestureMaxFingers = activeTouches.size;
    }

    // Palm rejection & pen-only canvas protection for single accidental touches
    var isPalmSize = (e.width > 36 || e.height > 36) && activeTouches.size === 1;
    var nearPen = activeTouches.size === 1 && (performance.now() - lastPenTs < 350);
    var penOnlyCanvas = penOnlyMode && activeTouches.size === 1 && e.target && e.target.tagName === 'CANVAS';

    if (isPalmSize || nearPen || penOnlyCanvas) {
      suppress(e);
      return;
    }

    if (activeTouches.size >= 2) {
      gestureConsumed = true;
      updateTwoFingerMetrics();
      suppress(e);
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
    if (!tracked) return;
    tracked.x = e.clientX;
    tracked.y = e.clientY;

    var moved = Math.hypot(tracked.x - tracked.startX, tracked.y - tracked.startY);
    if (activeTouches.size === 2 && moved > 10) {
      gestureMoved = true;
      gestureConsumed = true;
    } else if (moved > 20) {
      gestureMoved = true;
    }

    var isPalmSize = (e.width > 36 || e.height > 36) && activeTouches.size === 1;
    var nearPen = activeTouches.size === 1 && (performance.now() - lastPenTs < 350);
    var penOnlyCanvas = penOnlyMode && activeTouches.size === 1 && e.target && e.target.tagName === 'CANVAS';

    if (gestureConsumed || activeTouches.size >= 2) {
      updateTwoFingerMetrics();
      suppress(e);
      return;
    }
    if (isPalmSize || nearPen || penOnlyCanvas) {
      suppress(e);
    }
  }

  function onPointerEnd(e) {
    if (e.pointerType === 'pen') {
      lastPenTs = performance.now();
      return;
    }
    if (e.pointerType !== 'touch') return;
    if (!activeTouches.has(e.pointerId)) return;

    activeTouches.delete(e.pointerId);
    var wasConsumed = gestureConsumed;
    if (wasConsumed && !isOwnUi(e.target)) {
      suppress(e);
    }

    if (activeTouches.size < 2) {
      lastTwoCenter = null;
      lastTwoDist = null;
    }

    if (activeTouches.size === 0) {
      var elapsed = performance.now() - gestureStartTime;
      if (!gestureMoved && elapsed < 360) {
        if (gestureMaxFingers === 2) {
          sendShortcut('z', 'KeyZ', { ctrl: true });
          showHud('\u21B6 Undo');
          haptic();
        } else if (gestureMaxFingers === 3) {
          sendShortcut('Z', 'KeyZ', { ctrl: true, shift: true });
          showHud('\u21B7 Redo');
          haptic();
        } else if (gestureMaxFingers === 4) {
          setBarCollapsed(!barCollapsed);
          showHud(barCollapsed ? 'Bar Hidden' : 'Bar Shown');
          haptic();
        }
      }
      gestureMaxFingers = 0;
      gestureMoved = false;
      gestureConsumed = false;
    }
  }

  window.addEventListener('pointerdown', onPointerDown, true);
  window.addEventListener('pointermove', onPointerMove, true);
  window.addEventListener('pointerup', onPointerEnd, true);
  window.addEventListener('pointercancel', onPointerEnd, true);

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

    updateBtnState(barButtons.penOnly, penOnlyMode);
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
