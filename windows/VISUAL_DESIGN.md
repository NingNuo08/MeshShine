# MeshShine visual language — Windows 0.3.0

This is the integrated desktop visual candidate, building on the independently reviewed 0.3.0 control contract and the 0.2.0 visual prototype. Android is the visual source of truth, not a layout to stretch onto a desktop. The supplied video informed the desktop allocation of space only; no reference app assets, copied code, screenshots, or real user peer information are included.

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

Use the selected shared Splice brand asset from the same master as Android. No blue-cast surfaces, decorative gradients, fake glass blur, or unrelated accent palettes. Spacing is based on 4/8 logical units: 8 inside compact groups, 16 between regions, 24 around desktop content, 64 for the navigation rail. Native Segoe UI / Microsoft YaHei UI rather than copying mobile typefaces; hierarchy remains restrained: unified page title 23 DIP, primary count 54 DIP, rate 30 DIP, row 14 DIP, supporting text 11–13 DIP. Lime conveys positive observed activity/action; missing samples remain blank and offline/unknown retain text labels, not color-only signals.

Android glass navigation and Windows desktop native glass are both presentation layers, not data or routing behavior. On Windows preserve the existing brief 145ms page transition only when system client-area animation is enabled and high contrast is not active. No mandatory launch animation or expensive simulated refraction.

## Layout

- Top integrates application brand, current page title, activity status and actions into one 56 DIP row using WPF WindowChrome's native caption area. Version is displayed only in About. The app controls explicitly opt into native client hit-testing; a drag region and caption reserve remain. OS buttons remain themselves: no custom close/min/max artwork, Snap overlay, mouse-hook, or custom drag calculations. The width reserved for native captions derives from Windows metrics and available DWM bounds converted to DIP. Resize borders stay system-defined. High contrast or unavailable glass falls back to the original native system frame.
- Left is a compact 64 DIP rail. Icon controls retain their real accessible names, tooltips, keyboard focus, and 48 DIP targets.
- The primary canvas uses desktop space: one borderless white online-device count above a compact actual measured activity field and two subordinate rate metrics, then responsive device cards near the bottom of the available viewport. The viewport still scrolls at small heights. Overview cards show the existing snapshot and no invented network data.
- Device details open on a card/row action only. At >=980 DIP *content width* details dock at right; narrower content replaces the page with a single full-height detail area. The hidden page cannot expose a second scrollbar or hidden actions. Close or Escape returns to the original page/scroll position and makes its selection available for focus. A scope change or vanished selection closes the previous pane. Overview does not automatically open a detail just because the model has a default selected peer.
- Device directory, service links, settings and original view/update callbacks remain. No extra topology visual in this iteration. Future topology may show only current local peer observations, never invented remote-to-remote edges.
- Watch/close session are separate from the narrow user-confirmed Connect VPN / Disconnect VPN contract. Full content-driven labels fit in the supported narrow viewport. The foreground-session warning discloses first-session activation and last-session disconnection of the existing profile.

## Verification

Run `powershell -ExecutionPolicy Bypass -File windows/test-visual.ps1` from a checkout for the synthetic-only visual suite. It uses the existing .NET Framework C#5 compiler and fixture models, not Go, the installed Tailscale daemon, a real tailnet, or a browser. The test executable includes a deliberately synthetic embedded hash, never a distributable build. Renders are written to ignored windows/build/visual-prototype/screenshots. Detached WPF screenshots contain the real component layout, but DWM buttons are not in RenderTargetBitmap's visual tree; the fixture fills that reserved area instead of drawing fake buttons. Tests measure the complete English disconnect label and native caption boundary.

The harness also uses an off-screen, nonactivated, zero-opacity actual MainWindow with injected synthetic core. It checks the native WS_SYSMENU / thick frame / min/max style bits, WM_NCHITTEST for caption and all 8 edges/corners, native DWM caption hit regions when reported, and explicit foreground consent/real UI action routing through a fake core. Core reads remain zero at launch and on refused consent. No real network calls are made. It checks on-demand detail/dock/close, Escape, one detail canvas and visible copy/latency/service actions at 970x650, scope transition, light/Chinese/English, missing state, 144-DPI raster fixture, and system-palette fallback.

For integration, old tests that pressed an always-rendered detail button must first click a visible peer card or row. Do not loosen the observer consent, stale scope/epoch, or browser-action tests. A fixture render is not a production release gate.

Manual acceptance before a real release: actual per-monitor 100/150/200% scaling and moves, native system menu (right-click and Alt+Space), title drag and double-click restore, minimize/maximize/close, Windows 11 snap hover, drag-resize all edges on a real taskbar/work-area setup, keyboard tab / focus restoration, both themes, live high contrast changes, and reduced-motion settings. Verify DWM caption contrast and reserve in those modes. If native frame or snap fails on a supported OS, use the standard system frame rather than fake controls. The prototype does not establish these real-display behaviors from screenshots alone.

Network core, forwarding, bridge, LocalAPI, session lifecycle and reviewed 0.3.0 control contract are unchanged by the visual integration. The portable EXEs are unsigned local test artifacts.
