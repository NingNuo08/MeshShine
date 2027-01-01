# MeshShine visual language — Windows prototype

This is an incremental WPF visual prototype from Windows 0.2.0 (b827004). Android 1.4.0 is the visual source of truth, not a layout to stretch onto a desktop. The supplied video informed the desktop allocation of space only; no reference app assets, copied code, screenshots, or real user peer information are included.

## Shared visual tokens and platform adaptations

| Role | Android 1.4.0 | Windows dark prototype |
|---|---|---|
| True black canvas | #000000 | #000000 |
| Main neutral surface | #101010 | #101010 |
| Higher neutral surface | #1E1E1E | #1B1B1B (desktop cards) |
| Elevated interaction layer | #272727 | #252525 |
| Main text | #F3F3F3 | #F3F3F3 |
| Secondary text | #A7A7A7 | #A7A7A7 |
| Positive/activity accent | #C7FF33 | #C7FF33 |
| Contrast on lime | #090909 | #090909 |

Use the existing M brand asset. No blue-cast surfaces, decorative gradients, fake glass blur, or unrelated accent palettes. Spacing is based on 4/8 logical units: 8 inside compact groups, 16 between regions, 24 around desktop content, 64 for the navigation rail. Native Segoe UI / Microsoft YaHei UI rather than copying mobile typefaces; hierarchy remains restrained: page 30 DIP, metric 37 DIP, row 14 DIP, supporting text 11–13 DIP. Lime conveys positive observed activity/action; missing samples remain blank and offline/unknown retain text labels, not color-only signals.

Android glass navigation and Windows desktop native glass are both presentation layers, not data or routing behavior. On Windows preserve the existing brief 145ms page transition only when system client-area animation is enabled and high contrast is not active. No mandatory launch animation or expensive simulated refraction.

## Layout

- Top integrates application brand/title into WPF WindowChrome's native caption area. OS buttons remain themselves: no custom close/min/max artwork, Snap overlay, mouse-hook, or custom drag calculations. The width reserved for native captions derives from Windows metrics and available DWM bounds converted to DIP. Resize borders stay system-defined. High contrast or unavailable glass falls back to the original native system frame.
- Left is a compact 64 DIP rail. Icon controls retain their real accessible names, tooltips, keyboard focus, and 48 DIP targets.
- The primary canvas uses desktop space: three metric blocks, expanding actual measured activity field, then responsive device cards near the bottom of the available viewport. The viewport still scrolls at small heights. Overview cards show the existing snapshot and no invented network data.
- Device details open on a card/row action only. At >=980 DIP *content width* details dock at right; narrower content places an independently scrollable detail region below. Closing restores room and keyboard focus. A scope change or vanished selection closes the previous pane. Overview does not automatically open a detail just because the model has a default selected peer.
- Device directory, service links, settings and original view/update callbacks remain. No extra topology visual in this iteration. Future topology may show only current local peer observations, never invented remote-to-remote edges.
- Keep session Watch/close session separate from any future user-confirmed Connect/Disconnect control. The page's right-side header actions area allows the latter as an independent action; the caption should remain noninteractive except for the actual OS buttons.

## Verification

Run `powershell -ExecutionPolicy Bypass -File windows/test-visual.ps1` from a checkout for the synthetic-only visual suite. It uses the existing .NET Framework C#5 compiler and fixture models, not Go, the installed Tailscale daemon, a real tailnet, or a browser. The test executable includes a deliberately synthetic embedded hash, never a distributable build. Renders are written to ignored windows/build/visual-prototype/screenshots. Detached WPF screenshots contain the real component layout, but DWM buttons are not in RenderTargetBitmap's visual tree; the fixture fills that reserved area instead of drawing fake buttons.

The harness also uses an off-screen, nonactivated, zero-opacity actual MainWindow with injected synthetic core. It checks the native WS_SYSMENU / thick frame / min/max style bits, WM_NCHITTEST for caption and all 8 edges/corners, native DWM caption hit regions when reported, and explicit foreground consent/real UI action routing through a fake core. Core reads remain zero at launch and on refused consent. No real network calls are made. It checks on-demand detail/dock/close, scope transition, light/Chinese/English, missing state, 144-DPI raster fixture, and system-palette fallback.

For integration, old tests that pressed an always-rendered detail button must first click a visible peer card or row. Do not loosen the observer consent, stale scope/epoch, or browser-action tests. A fixture render is not a production release gate.

Manual acceptance before a real release: actual per-monitor 100/150/200% scaling and moves, native system menu (right-click and Alt+Space), title drag and double-click restore, minimize/maximize/close, Windows 11 snap hover, drag-resize all edges on a real taskbar/work-area setup, keyboard tab / focus restoration, both themes, live high contrast changes, and reduced-motion settings. Verify DWM caption contrast and reserve in those modes. If native frame or snap fails on a supported OS, use the standard system frame rather than fake controls. The prototype does not establish these real-display behaviors from screenshots alone.

Network core, forwarding, bridge, local API, session lifecycle, package/signature and control contract are unchanged by this prototype.
