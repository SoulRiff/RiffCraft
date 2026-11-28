# RiffCraft

**Plug your real electric guitar into Minecraft.** Play live through your audio interface — pedals, amps and cabinets included — and hear your tone right there in the world.

NeoForge 1.21.1 · Java 21 · v0.1.0 · [中文说明](README.md)

## Features

- **77 guitars** (23 models in their factory finishes), electric and acoustic. Every brand and model is a tribute name, and the shapes are measured from real photos and openly licensed outlines. Hover for a quick summary, hold Shift for the full spec sheet.
- **Playing**: guitar in your off hand, pick in your main hand, right-click to play. Proper playing poses and strumming in first and third person; press Space to stomp a footswitch; press **K** for audio settings (device, channel, buffer, level meter, latency estimate and "My guitar's pickup").
- **12 pedals**: overdrive, two distortions, fuzz, compressor, chorus, phaser, auto-wah, delay, reverb, noise gate and a tuner (mutes your output and shows the note on screen).
- **5 amps**: a British head in the JCM800 spirit, an American clean combo (Twin-style), a class-A combo (AC30-style), a high-gain head (Rectifier-style) and a thick British head (Rockerverb-style), plus 4x12 cabinets. The tube modelling runs 4x oversampled for a smooth, non-digital breakup.
- **Pickup matching**: tell the game what pickups your real guitar has, and each in-game model gets its own pickup character.
- **Real cabling**: instrument, patch and speaker cables are sagging cable entities; three pedalboard sizes; a wireless receiver; and if the signal breaks, the game tells you where.
- **Strings & straps**: guitars need strings to play, and the strings wear out with use, so restring whenever you like. Sixteen strap colours, visible on the guitar.
- **Display**: guitar stand, wall hanger and glass display case.
- **Hardware-style UIs**: amp and pedal screens are the actual front panels, with knobs you drag.
- **Shaders**: every texture ships LabPBR normal and specular maps; works with shader packs and vanilla-style PBR resource packs.
- Six pick gauges, survival recipes and block drops.
- **Open API**: addons can add pedals, amps and guitars, insert processing into the signal chain (loopers, recording), and listen to the output and play events. See [docs/EXTENDING.md](docs/EXTENDING.md) §0.

## What you need

- An audio interface (or any input your computer sees) and a guitar.
- **Avoid echo**: turn off Direct Monitor on your interface, don't run external amp sims or IRs, send a clean DI signal, and use headphones if you can.
- macOS asks for microphone permission the first time (System Settings → Privacy & Security → Microphone). On Windows, turn on "Let desktop apps access your microphone".
- For shaders: Sodium + Iris (NeoForge builds) and any LabPBR shader pack.

## Build

```bash
./gradlew runClient      # dev client
./gradlew build          # build/libs/riffcraft-0.1.0.jar → put it in .minecraft/mods
```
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
