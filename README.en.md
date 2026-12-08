# RiffCraft

**Plug your real electric guitar into Minecraft.** Play live through your audio interface — pedals, amps and cabinets included — and hear your tone right there in the world.

NeoForge 1.21.1 / Fabric 1.21.1 · Java 21 · v0.1.1 · [中文说明](README.md)

## Features

- **77 guitars** (23 models in their factory finishes), electric and acoustic. Every brand and model is a tribute name, and the shapes are measured from real photos and openly licensed outlines. Hover for a quick summary, hold Shift for the full spec sheet.
- **Playing**: guitar in your off hand, pick in your main hand, right-click to play. Proper playing poses and strumming in first and third person; press the footswitch key to stomp a pedal (Space on NeoForge, G on Fabric); press **K** for audio settings (device, channel, buffer, level meter, latency estimate and "My guitar's pickup").
- **12 pedals**: overdrive, two distortions, fuzz, compressor, chorus, phaser, auto-wah, delay, reverb, noise gate and a tuner (mutes your output and shows the note on screen).
- **5 amps**: a British head in the JCM800 spirit, an American clean combo (Twin-style), a class-A combo (AC30-style), a high-gain head (Rectifier-style) and a thick British head (Rockerverb-style), plus 4x12 cabinets. The tube modelling runs 4x oversampled for a smooth, non-digital breakup.
- **Pickup matching**: tell the game what pickups your real guitar has, and each in-game model gets its own pickup character.
- **Acoustic body simulation**: acoustic models add a body voicing for their shape (dreadnought, jumbo or cutaway GA): air resonance, top resonance, high-end sparkle and short in-body reflections, so your electric DI sounds like an acoustic.
- **Real cabling**: instrument, patch and speaker cables are sagging cable entities; three pedalboard sizes; a wireless receiver; and if the signal breaks, the game tells you where.
- **Strings & straps**: guitars need strings to play, and the strings wear out with use, so restring whenever you like. Sixteen strap colours, visible on the guitar.
- **Display**: guitar stand, wall hanger and glass display case.
- **Hardware-style UIs**: amp and pedal screens are the actual front panels, with knobs you drag.
- **Shaders**: every texture ships LabPBR normal and specular maps; works with shader packs and vanilla-style PBR resource packs.
- **Live multiplayer audio**: when another player strums, you hear their *processed* guitar in real time if you are nearby (48 blocks by default), with distance fade and left/right panning. Listeners **don't need an audio interface**; ordinary headphones or speakers are enough. The "Other players" group in the **K** menu lets you switch it on or off, set the volume (0-200%), mute individual players, and shows the output status.
  - Nearby players hear you too while you play. The first time your playing is sent on a server, a chat message tells you once; to stop it, turn off "Let nearby players hear me" under **K** → Other players (nothing is encoded or uploaded then). A singleplayer world that isn't open to LAN never encodes or uploads.
  - Server owners can switch it off or tune it in `config/riffcraft-server.json` (`liveAudio`: `enabled`, `range`, `maxBytesPerSecond`). `range` is 8-48 blocks (values outside are clamped, because the client's distance fade reaches zero at 48). Each player receives at most the 8 nearest players at once.
  - 0.1.0 and 0.1.1 can join each other (on both NeoForge and Fabric); live audio only works when both have 0.1.1.
  - Bluetooth tip: don't use a headset's own microphone as the input. That puts it in hands-free "call mode" with poor sound and high latency. Use your interface or the built-in mic as input and keep the headset for output only; the K menu shows a warning when it detects this.
- Six pick gauges, survival recipes and block drops.
- **Open API** (v2, shared by both loaders): addons can add pedals, amps and guitars, insert processing into the signal chain (loopers, recording), and listen to the output and play events. See [docs/EXTENDING.md](docs/EXTENDING.md) §0.

## What you need

- An audio interface (or any input your computer sees) and a guitar.
- **Avoid echo**: turn off Direct Monitor on your interface, don't run external amp sims or IRs, send a clean DI signal, and use headphones if you can.
- macOS asks for microphone permission the first time (System Settings → Privacy & Security → Microphone). On Windows, turn on "Let desktop apps access your microphone".
- For shaders: Sodium + Iris and any LabPBR shader pack (use the NeoForge builds on NeoForge; on Fabric, Sodium 0.6+ already implements the Fabric Rendering API, so the LEDs glow without Indium).

## Windows low-latency audio (WASAPI)

On Windows the native WASAPI backend is the default ("Backend: auto"). On a USB interface with exclusive mode the round trip is about **22 ms**, against roughly 100 ms on the old OpenAL path.

- For exclusive output, pick the interface **explicitly as Output** in the K menu (leaving Output on Default never goes exclusive). Exclusive mode is used only when your guitar output device is **not** the one Minecraft plays its own sound through, so game audio is never taken away or muted. When they are the same device, output falls back to shared low-latency (about a 10 ms period). You can switch exclusive mode off in the K menu at any time.
- Recommended setup: a wired interface plus headphones, game sound on a different device (Options → Music & Sounds → Output Device), Direct Monitor off on the interface, and no Bluetooth headset microphone.
- Crash protection: before WASAPI starts, a lock file (`config/riffcraft-wasapi.lock`) is written and removed after a few stable seconds. If the previous run crashed inside WASAPI, this launch uses OpenAL instead and tells you once in chat.
- Any failure falls back to OpenAL rather than crashing the game. The K menu has a **Retry WASAPI** button, so after changing or replugging a device you don't need to restart.
- Unstable exclusive mode (constant crackle) is detected automatically in the first seconds of playing: that device falls back to shared low-latency and is remembered until you press **Retry WASAPI** in the K menu. When exclusive capture starts, the input is muted for about 0.8 s (to skip the interface's start-up noise) and then fades in.

## Build

```bash
./gradlew :neoforge:runClient   # dev client (NeoForge)
./gradlew :fabric:runClient     # dev client (Fabric)
./gradlew build                 # builds both jars; drop the one for your loader into .minecraft/mods:
#   neoforge/build/libs/riffcraft-neoforge-1.21.1-0.1.1.jar
#   fabric/build/libs/riffcraft-fabric-1.21.1-0.1.1.jar
```
- **NeoForge**: NeoForge 1.21.1. **Fabric**: Fabric Loader 0.16.14 or newer, and Fabric API (nothing else is required).
- Layout: `common/` (all game code and assets) plus `neoforge/` and `fabric/`; see [docs/ARCHITECTURE-AND-PORTING.md](docs/ARCHITECTURE-AND-PORTING.md) §0.
- Settings live in `config/riffcraft-client.json`. An old `riffcraft-client.toml` is migrated once on first launch and left untouched.

### Known differences on Fabric
- The footswitch key defaults to **G**, because Fabric has no key-conflict context. If you rebind it to Space, either jumping or the footswitch will stop working, since only one mapping per key fires.
- LEDs and gem lights glow through the Fabric Rendering API. This needs a renderer that implements the Fabric Rendering API: vanilla's Indigo, or Sodium 0.6+.
- Guitar displays skip frustum culling on Fabric (the distance limit still applies).

Assets (models, textures, language files, recipes) are produced by the Python generators in `tools/` (Python 3 + Pillow).

## Docs

| Document | What's inside |
|---|---|
| [docs/EXTENDING.md](docs/EXTENDING.md) | Addon API and how to add guitars, pedals, amps and new devices; where a looper, drum machine or Create integration would plug in |
| [docs/ARCHITECTURE-AND-PORTING.md](docs/ARCHITECTURE-AND-PORTING.md) | Architecture, the audio engine, a porting checklist for other versions/loaders, lessons learned |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Rules and test commands for contributors |
| [CREDITS.md](CREDITS.md) | Asset sources and licences |

(Most docs are written in Chinese with English headings; English contributions to the docs are very welcome.)

## License

[MIT](LICENSE), except headstock outline data derived from CC BY-SA sources (see [CREDITS.md](CREDITS.md)), which stays CC BY-SA.

Live jam audio bundles Concentus (a pure-Java Opus port, BSD-3-style licence); see [CREDITS.md](CREDITS.md).
