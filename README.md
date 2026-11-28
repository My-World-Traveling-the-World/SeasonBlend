# Season Blend

Minecraft 1.21.1 / Fabric client mod that makes HomeostaticSeasons' season change feel
smooth and cinematic.

- **Every season change**: the block colours themselves cross-fade from the outgoing
  season to the incoming one (grass / foliage / water vertex colours), re-meshing the
  visible chunks in rings outward from the player, so the change reads as a soft wave
  instead of a hard flip.
- **Major season changes only** (late spring→early summer, late summer→early autumn,
  late autumn→early winter, late winter→early spring): a ~9 s cutscene split in two
  around the colour change - fade to black, fade into a detached camera behind/above
  the player, a first camera move over the old season, a season-tinted wash that hides
  the colour swap, a second camera move over the new season, then fade out and
  restore the player view.

Soft dependency: idles when HomeostaticSeasons is absent. The chunk re-mesh path uses
Sodium (reflection); without Sodium the vanilla reload is kept.

## Commands

```
/seasonblend cinematic   # play the cutscene now (preview)
/seasonblend blend       # run one colour transition now (preview)
```

Esc aborts the cutscene immediately.

## Config

`config/seasonblend.properties` (written on first launch):

```properties
enabled=true              # master switch
blendDurationMs=8000      # colour transition length
remeshIntervalMs=250      # ms between two ring refreshes
ringsPerStep=1            # chunk rings refreshed per step
seasonChangeTimeOfDay=2000 # time of day (ticks) a season change lands; 0=06:00, 2000~08:00

cinematicEnabled=true
cinematicFadeOutMs=700
cinematicFadeInMs=700
cinematicPartMs=2500      # each visible camera segment (old / new season)
cinematicSwapMs=1500      # wash that hides the colour swap
cinematicRestoreMs=700
cinematicLetterboxPercent=8.0
cinematicCamBack=5.0      # camera offset behind the player (blocks)
cinematicCamUp=4.5        # camera offset above the eyes
cinematicCamSide=0.0      # camera offset to the right
cinematicPitchStart=32.0  # start looking down
cinematicPitchEnd=0.0     # end looking at the horizon
cinematicDolly=6.0        # forward travel during the shot
cinematicInvulnerable=true
cinematicDebug=false      # per-second shot trace
cinematicWashAlpha=0.85   # peak opacity of the season wash
cinematicWashParticles=40 # falling petals / leaves / snow count
```

## How it works

1. Reads the season from `homeostaticseasons.api.HomeostaticSeasonsAPI` via reflection.
2. On a change it snapshots the colours returned so far (the outgoing season) and
   starts an eased 0..1 blend.
3. `ClientWorld.calculateColor` is redirected: every rebuilt chunk bakes
   `mix(oldColour, newColour, progress)`, so the world fades instead of flipping.
4. `WorldRenderer.reload()` (Mojang `allChanged`), which HomeostaticSeasons calls on
   every season refresh and which blocks the render thread for 400-800 ms on this
   pack, is intercepted and replaced with `ClientWorld.reloadColor()` plus an
   asynchronous Sodium re-mesh that walks the visible chunks ring by ring outward.
5. The camera pose is written right after `GameRenderer.renderWorld` calls
   `Camera.update(...)`, i.e. after every other camera mod, and the player input is
   frozen by redirecting `Input.tick` inside `ClientPlayerEntity.tickMovement`.
6. Fades and letterbox bars are drawn from a TAIL injection on `InGameHud.render`,
   so they still appear while the HUD is hidden. No `Screen` is opened (that would
   pause singleplayer and freeze the shot).

## Build

Gradle 8.6 + JDK 21:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
$env:GRADLE_USER_HOME = 'D:\gradle'
cd D:\1\mods\SeasonBlend
gradle-8.6\bin\gradle.bat build -x remapSourcesJar --no-daemon
```

Output: `build-out/libs/seasonblend-0.1.0.jar` (the default `build/` directory is
redirected because a Windows process keeps locking `build/libs`).

## Notes

- Mixin config is `required:false` with `injectors.defaultRequire:0`: an injection
  that does not match degrades to "feature off" instead of crashing the game.
- `dev/probe/WorldRendererProbeMixin.java` is a development-only probe (logs reload
  callers and duration). It is not part of the build; copy it back under
  `src/main/java/com/hibiscus/seasonblend/mixin/` and list it in the mixin config to
  measure again.
