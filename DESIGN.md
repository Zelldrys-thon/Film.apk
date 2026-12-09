# CinemaHub — Design & Motion System Direction

> Design Read: Native Android cinema streaming application for Indonesian viewers, in a focused dark-theatre visual language, Dial: ENERGY 2 / RHYTHM 2 / MOTION 2.

## 1. Visual Identity & Palette (R-29, R-31)
- **Canvas & Surfaces (3 neutral layers)**:
  - `#080A10` (`bg_dark`) — Theatre-black base to keep poster artwork and video playback as the sole focal point.
  - `#121622` (`bg_surface`) — Primary card and floating-window surface with `1dp` `#22293B` hairline border.
  - `#1A2030` (`bg_surface_elevated`) — Elevated sheets, mini-player, and active selection states.
- **Accents (restrained, purposeful)**:
  - `#38BDF8` (`cinema_primary`) — Primary interactive controls (Watch, active tabs, focus rings).
  - `#F5B731` (`vip_gold`) — Reserved strictly for CinemaHub VIP tier status and 1080p/Download entitlements.
- **Typography**:
  - `sans-serif-black` / `sans-serif-bold` for movie titles and section headers; `sans-serif` for synopses and metadata; `monospace` strictly for license codes and Device IDs.

## 2. Global Motion System (GPU Transform & Opacity Only)
- **Core Easing**: Smooth cubic-bezier ease-out (`cubic-bezier(0.22, 1, 0.36, 1)` via `PathInterpolatorCompat.create(0.22f, 1f, 0.36f, 1f)`) for entrances; ease-in-out for state toggles. No mechanical linear easing on UI transitions.
- **Duration Tokens**:
  - **Micro-interaction (`140ms`)**: Button press (`scale 0.96`), chip toggle, pointer hover (`scale 1.03`).
  - **Component transition (`220ms`)**: Tab switching, floating dropdowns (`alpha 0->1`, `translationY -8dp->0`), toast pills, image crossfade.
  - **Floating Window & Modal (`280ms`)**: Movie Detail floating window (`scale 0.94->1.0`, `alpha 0->1`, backdrop dim `0->0.72`), Search window, Mini-Player dock/expand.
  - **Page transition (`260ms`)**: Activity/Fragment cross-fade with `6dp` subtle slide.
- **Reduced Motion Compliance (`R-39`)**:
  - Checks `ValueAnimator.areAnimatorsEnabled()` and `Settings.Global.ANIMATOR_DURATION_SCALE`. When disabled, transitions complete immediately (`0ms`) without skipping state callbacks.

## 3. Floating Window Architecture
1. **Movie Detail Floating Window**: Tapping any poster opens a centered/floating detail window (`280ms` scale + fade over dimmed backdrop) with artwork, metadata, synopsis, Season/Episode picker, Watch, Download (VIP), and full detail view.
2. **Floating Navigation / Filter Bar**: Quick-action menus and genre filters animate smoothly (`180ms` opacity + slight Y offset) without shifting underlying layout.
3. **Persistent Mini-Player**: Minimizing `PlayerActivity` hands off the live `Media3 ExoPlayer` via `PlaybackSessionManager` to a floating dock window above the bottom bar in `MainActivity`, keeping playback uninterrupted with Expand and Close actions.
4. **Search Window**: Smooth scale + fade overlay with `DiffUtil` list updates (zero flicker) and immediate keyboard focus.
