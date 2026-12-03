<div align="center">

# Aventura · Fabric 26.3

**Explore legendary sanctuaries, encounter trainers, and challenge Kanto.**

[Features](#features) · [Requirements](#requirements) · [Building](#building) · [Credits and licenses](#credits-and-licenses)

</div>

> **Experimental community addon.** Aventura combines and adapts third-party
> adventure content for the unofficial Cobblemon 26.3 port. It is not endorsed
> by the original projects. Back up worlds and use a separate test instance.

## Features

- LegendaryStructures and Legends Untold locations adapted to 26.3.
- Regis locations, Kanto gyms and the Pokémon League.
- Trainer integration and configurable legendary encounters.
- A vanilla-furniture build and an optional Macaw Furniture variant.

The source describes the experimental `0.7.0-dev` addon, not a complete
modpack. Survival progression, visual inspection of every structure and
authenticated multiplayer are not fully validated.

An [experimental dev.1 pre-release](https://github.com/hugolsramos01-bit/cobblemon-aventura-26.3-public/releases/tag/aventura-0.7.0-26.3-dev.1)
provides separate vanilla and Macaw JARs. Install only one variant.

On 2 December 2026, the source snapshot passed 39 required server GameTests
with the Cobblemon 1.8.2 development runtime and RCT. The separate Macaw
conversion validated 537 referenced block states; visual placement and the
public 1.8.4 combination still need their own checks.

## Requirements

Minecraft Java **26.3**, Fabric Loader **0.19.5+**, Java **25**, compatible
Fabric API, [Cobblemon 26.3](https://github.com/hugolsramos01-bit/cobblemon-26.3-fabric-port)
and [RCT Mod](https://github.com/hugolsramos01-bit/rctmod-26.3-fabric-port)
with its RCT API. The Macaw variant additionally needs a matching 26.3 build of
Macaw's Furniture. The source build currently uses a locally published
Cobblemon 1.8.2 development runtime; its public 1.8.4 integration requires
separate validation. Use matching addon builds on client and server.

## Building

Install JDK 25 and Python 3. Before building, publish the Cobblemon port's
`1.8.2+26.3` development runtime to Maven local. The RCT port provides a
[Windows preparation script](https://github.com/hugolsramos01-bit/rctmod-26.3-fabric-port/blob/fabric/26.3-public-candidate/scripts/prepare-cobblemon-runtime.ps1)
that accepts a Cobblemon checkout via `-CobblemonPath`. Run `./gradlew assemble`
or `gradlew.bat assemble` on Windows to build the JAR. The build generates data
from `content/` and the world-generation policy; it is not yet a clean-room
one-command build because of the local Cobblemon dependency. Additional test
profiles require separate compatible mod JARs. The `build` task also runs
server GameTests: supply the 26.3 RCT API, RCT Mod and Forge Config API Port
JARs using `-PrgsRuntimeMods="path/to/rctapi.jar;path/to/rctmod.jar;path/to/forgeconfig.jar"`.
Separate paths with semicolons on all platforms, as expected by this project.

The converted gym structures are tracked inputs, so a normal build does not
download or regenerate them. To intentionally re-import RGS, first install
`nbtlib==2.0.4` into `build/research/python`, then run `gradlew.bat importRgs`
(or `./gradlew importRgs`):

```sh
python -m pip install --target build/research/python nbtlib==2.0.4
```

The importer downloads the pinned original file, checks its SHA-256 and updates
generated content; review its changes before committing them.

To build the Macaw variant, install `nbtlib` as above and run
`./gradlew buildMacawVariant` (or `gradlew.bat buildMacawVariant`). The task
downloads pinned upstream RGS and Macaw artifacts and checks their hashes.

## Credits and licenses

This addon adapts [LegendaryStructures](https://modrinth.com/datapack/legendarystructures),
[Legends Untold](https://modrinth.com/datapack/cobblemon-legendary-structures),
[Radical Gyms](https://modrinth.com/datapack/radical-gyms-cobblemon) and
[Cobblemon - Legendary](https://modrinth.com/datapack/cobblemon-legendary).
The original projects and their contributors deserve the credit for their
structures and content. See [`content/LICENSES`](content/LICENSES) for source
versions, attribution, license information and the recorded discrepancy in
LegendaryStructures' platform metadata. The different upstream materials do
not all have the same license.

See the [26.3 community port index](https://github.com/hugolsramos01-bit/cobblemon-26.3-ecosystem)
for related projects and their test status. No user-provided private Pokémon
voice pack is included in this source snapshot.
