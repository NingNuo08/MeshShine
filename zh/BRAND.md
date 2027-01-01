# MeshShine Splice / 接力

The owner selected candidate C: one curved step-shaped route and two separate circular nodes. The checked-in `meshshine_splice.svg` is the sole geometric source, not a third-party mark. `splice_mark.py` uses that SVG for the Android vector and supersampled raster fallbacks and the Windows icon frames. Disconnected status has a visibly broken middle segment, but uses the same terminals and node circles. The connected and disconnected alpha masks are the same under white or dark ink.

Regenerate only assets for the platform being edited:

- Android: `python zh/brand_assets.py`; static checks `python zh/check.py`; optional Pillow pixel checks `python zh/verify_splice_pixels.py --android`.
- Windows: `python zh/splice_mark.py --windows`; optional Pillow pixel checks `python zh/verify_splice_pixels.py --windows`.

Both generate the same 512px `metadata/en-US/images/icon.png` from the mother mark. The Android app retains its existing 108dp adaptive/monochrome resources, 24dp masks, theme-aware splash and 160 ms native scale animation without adding a wait. The explicit notification helper provides only a small monochrome status icon; the legacy badge file remains for compatibility with the rebuild overlay and is not a large notification icon. The Windows shell uses the embedded metadata PNG for its window, navigation and About mark, and the existing executable resource ICO provides 16, 24, 32, 48, 64, 128 and 256px independently rendered frames. No tray or additional splash entry is introduced.

Pixel tests verify 16/24/32px connected and disconnected component counts, equal light/dark alpha, foreground/background contrast, adaptive safe radius, and exact committed PNG/WebP/ICO match. The render preview is not an installed device screenshot. On an OEM launcher, theme/mask and process caches are outside the application's direct control; test an actual update before release.
