# Minecraft Agent

Minecraft 26.4.1 (Mojang names, unobfuscated), Java 25, Kotlin. Root package `net.ccbluex.agent`.

| Module | Artifact (`net.ccbluex`) | Builds with | Needs |
|---|---|---|---|
| `common/` | `minecraft-agent-common` | `agent.neutral` | - |
| `v26_4_1/adapter/` | `minecraft-agent-adapter` | `agent.shared` (Loom, server jar) | common |
| `v26_4_1/fabric/` | `minecraft-agent-fabric` | `agent.fabric` (Loom, client) | common, adapter |
| `v26_4_1/paper/` | `minecraft-agent-paper`, plugin jar (classifier `plugin`) | `agent.paper` (paperweight) | common, adapter |
| `v1_8_8/spigot/` | `minecraft-agent-spigot`, plugin jar (classifier `plugin`) | `agent.spigot` (Spigot 1.8.8 jar) | common |
| `native/` | `minecraft-agent-natives`, one classifier per target | `agent.natives`: Cargo (`agent`, `ffi`) when installed | Rust |
| `native/azalea/` | - | Cargo, own workspace, pinned nightly | `native/agent` |
| `gradle/build-logic/` | - | convention plugins and checks | - |

- `common/` holds everything that runs on every game version: the `world` game types, `simulation` (a player whose keys
  are known), `prediction` (one whose keys are not), `pathfinder`, `navigation`, `skills` and the Bukkit layer
  (`net.ccbluex.agent.bukkit`: `Bots`, `Bot`, `BotBody`, `/agent`). It compiles against spigot-api 1.8.8, the oldest
  API a supported server runs, so it links on every one. A platform implements the internal `Platform` and names it in
  `META-INF/services/net.ccbluex.agent.bukkit.Platform`; `paper` and `spigot` are friends of `common` and use its
  internals.
- `common` sees only the game types of `world` (Mojang names); `checkGameClasses` fails on `net.minecraft`,
  `com.mojang` or `org.bukkit.craftbukkit` in its main sources or classes. An adapter converts at the boundary with
  `toAgent()`/`toMinecraft()`; hosts call `defineGameTypes()` once the registries are frozen.
- `v26_4_1/adapter` compiles against the vanilla server jar only (`serverOnlyMinecraftJar()`), so its classes link on
  the Fabric client and on Paper. `checkClientClasses` fails on `net.minecraft.client` or `com.mojang.blaze3d` there.
- Unit tests of `common` build worlds with Minecraft's blocks and items through `testFixtures(":v26_4_1-adapter")`
  (`MinecraftBootstrap`, `TestWorld`, `TestLevel`), which brings the game's jar onto their test classpath. The
  fixtures are not published. A `TestWorld` takes another `mechanics` to test a game version's rules.
- The Paper plugin jar bundles the library modules; Kotlin and coroutines come from `libraries` in `plugin.yml`
  (write `libraries: ${libraries}` and `version: "${version}"`, the build fills them in).
- `v1_8_8/spigot` is its own adapter for 1.8.8 (`v1_8_R3`, Spigot's obfuscated names; decompile the server jar to
  read them). Block states are by section id (`block id << 4 | data`, not `Block.getCombinedId`); shapes come from the
  server's block code on the main thread, so `snapshot` copies them for blocks whose shape depends on neighbours.
  Its plugin jar bundles Kotlin and coroutines (1.8 has no `libraries`), and SLF4J relocated: servers that ship
  SLF4J 1.7 would otherwise load their own API, which never finds the bundled provider.
- `native/` is the Rust core. `agent` knows no host: `world` (blocks; a `Region` is a copy for other threads),
  `simulation` (the player tick), `pathfinder` (walking, flying and gliding routes, parkour runs in `run`),
  `navigation` (follows a route through a `Body`, picks its keys by simulating the next ticks), `tick` (waits and
  guards as futures), `item` (inventory, menus, recipes),
  `prediction` (where a player will be in some ticks), `skills` (`Agent` runs them on a `Body`, `obtain` plans through
  them), `testing` (small worlds for tests and benches, `testing::arena` for fights against a scripted opponent).
  `skills::fight` picks moves, targets and blocks by `Scores`, which a host changes; what it does besides striking is a
  `Technique`. A change to it is compared with the `duels` table at the same seeds.
  A tick that lets go of an item neither strikes nor uses one, as in the client; the tests of both arenas watch it.
  A skill is a pure choice plus an async run as an `Agent` method; what it does each tick is a `Task`.
  `requires`, `within` and `TickScope::start` box what they run: a run stays a few KB and fits the 512 KB stack of a host
  (`tests/skills/stack.rs`).
  `agent.survive(work)` stops `work` while a `Need` exists (hide, sleep, eat). `skills::build` builds a `Blueprint`:
  `Palette` names the states, `ways` says where to click and look. `skills::flight` flies with the followers of
  `navigation::flight`: `Flying` aims only where the player's box gets to, `Landing` tries descents with the player
  tick. `obtain::Sources` are the chests and offers `obtain` knows. Long work goes through `Agent::compute`, whose
  jobs the host runs on other threads (`take_jobs`).
  `ffi` is its C ABI, which only converts and checks: a changed function or struct raises `ma_abi_version` and `NativeLibrary.ABI`.
  `net.ccbluex.agent.natives` in `common` wraps it, `blockRegistry()` and `toNative()` of an adapter fill it.
  `PlayerSenses` shows it a player's inventory, state and the entities around it from the types of `world`, so a new
  field of `skills::Entity` needs its place in `ffi::entity` and there.
  `NativeFight` has the library play `Fight.builtIn` through `PlayerActions`, a table of functions it calls while it
  ticks; `BuiltInFight` plays what it cannot (`canFight`). A changed fight is compared on `fightBenchmark` with the
  `duels` table; `JAVA_TOOL_OPTIONS=-Dnet.ccbluex.agent.native=none` runs it on Kotlin alone.
  `NativeVoidRescue` does the same for `VoidRescue.builtIn`, with `VoidSafety` until the blocks are copied.
- `skills::games` plays rounds: `Agent::play(mode, host)` takes a `GameMode` (`Duels`, `SkyWars`, `BedWars`, `Blitz`) and a `Host`,
  whose `Signs` say what the titles, chat and sidebar of `Body::screen` mean. Nothing of a server is in the library.
  SkyWars scores its next `Plan` from a `Situation`, both plain data. `skills::shop` picks and buys from a `Catalogue`.
  `BedWars` lives through deaths (`GameMode::respawns`); the bots of a team share a `Match`, whose plan hands out cells of
  the bed's cover and errands. `SkillLevel::place_pause` sets how fast they bridge, measured against people.
- `NativeAimControl` has the library aim for `AimControl`; a host's own `Mixture` is asked through `PlayerActions`.
- `native/azalea` plugs `agent` into azalea, pinned to a commit; `agent` never depends on it. `blocks` builds the
  registry from azalea's tables, checked against `testdata/blocks.txt` of `BlockRecordsTest`; `body` is its
  `skills::Body`. A dug block stays in the copied world until the server confirms it (`body/digging.rs`); only the
  player tick sees it gone at once. `tests/body/packets.rs` checks without a server what a tick sends: the packets,
  order and looks of the client. The server tests are `#[ignore]`d and need `MINECRAFT_SERVER=<vanilla server.jar>`;
  `survival` and `flight` play a natural world (`SURVIVAL_SEED`), `TICK_RATE=100` runs `survival` and `building`
  faster. `timer` runs all due ticks in one frame. `schematic` reads `.litematic` and `.schem`.
- `WalkSearch` in `common` runs the walking search of `native/agent/src/pathfinder` when the library is loaded and
  the level's snapshot is a `SharedSnapshot`; `Planning.kt` falls back to Kotlin's `RouteSearch`. A change to a walking
  move belongs in both: `native/agent/testdata/walk-*.txt` holds Kotlin's results, which Rust may never exceed.
- `NativeWalk` lets `native/agent/src/navigation/follower.rs` walk a route tick by tick where the library can, and leaves
  any tick to Kotlin's `Follower`: bridges, pillars, key timing, a platform without `SharedLevel` and `SharedPlayer`,
  blocks not copied yet. Breaking and opening are the library's: it calls `BlockActions` through `BlockInteractions`, which
  has the last word on every click. A cut route stays with Kotlin until there is a new one. `LiveBlocks` keeps the
  blocks around the players in the library: the game thread copies sections in slices of a tick, other threads decode
  them; later only what the host reports as changed. The next plan of a walk is a `Draft` that a thread of `ffi` works
  out between two ticks. `rehearse` runs the native tick off the game thread when a server starts.
- `SlicedSearch` is what walking, flying and parkour searches of the library share: slices of time, and Kotlin going on
  when the library fails. A parkour search (`createRunFinder`) works on threads of its own, its slices only wait for them. `LivePassage` steers an elytra natively over copies of the blocks around the player, else in Kotlin.
- Flights and airways share `pathfinder/space` (open cells, the search) and `pathfinder/field` (steps to a goal). The
  field fills on the CPU or, with the cargo feature `gpu`, in a shader: both give the same numbers and `Fields` takes the
  faster one (`-Dnet.ccbluex.agent.fields=cpu|gpu|auto`): the CPU starts and hands over when its growth says it pays
  (`testdata/floods.txt`: region, bricks, open cells, steps, least steps with later goals, ms on CPU and GPU, cells
  reached every 8 steps).
  Goals of a stage start the field at the steps left from them (`Later`); the shader runs four steps a round.
  `-PnativeFeatures=gpu` builds the library with it. All `Fields` share one device that is never closed: the Vulkan
  loader crashes when one thread opens or closes a device while another names objects, opens one or makes a swapchain.
  `ma_gpu_stop` ends its work before the host quits.
- Gradle builds the library for this machine only; `-Pnatives=<dir>` takes `<target>/<file>` of all eight targets as the
  `natives` jobs of `build.yml` build them, and publishing to a repository fails without all of them. A new target goes
  into `agent.natives`, both matrices of `build.yml`, `about.toml` and `LibraryTarget`.
- `natives.properties` in `common` lists size and SHA-256 per target; `LibraryCache` lets nothing else onto the disk.
- `nativeSource` in `gradle.properties` is the default of every host: `bundled`, or `download` for releases
  (snapshots always bundle). Cargo features per target: `features` in the `natives` matrix, locally `-PnativeFeatures`.
- Local builds use forge when `~/.forge` has it: quicker to build, a slower library. Benchmark with
  `-PnativeTool=cargo`.
- `agent.platform` modules load the library in the background; code checks `NativeLibrary.isAvailable` first and has a
  Kotlin fallback. `common/src/smoke` runs on every target in CI, with the packaged jars.
- The 1.8.8 server jar is not published: pass a local one as `-PserverJar=<jar>` to `runServer`/`runSmoke`
  and never commit or name it.
- Dependency repositories are in `agent.kotlin`, not in settings: Loom and paperweight add project repositories,
  which make Gradle ignore the settings ones.

## Commands

The container is shared and capped at 20G. Always serialize Gradle and cap memory:

```sh
flock /tmp/minecraft-agent-gradle.lock ./gradlew -Dorg.gradle.jvmargs=-Xmx2g build
flock /tmp/minecraft-agent-gradle.lock ./gradlew -Dorg.gradle.jvmargs=-Xmx2g updateKotlinAbi   # after an intended API change
timeout 900 flock /tmp/minecraft-agent-gradle.lock xvfb-run -a -s "-screen 0 1280x720x24" ./gradlew -Dorg.gradle.jvmargs=-Xmx2g :v26_4_1-fabric:runClientGameTest
timeout 600 flock /tmp/minecraft-agent-gradle.lock ./gradlew -Dorg.gradle.jvmargs=-Xmx2g :v26_4_1-paper:runServer
timeout 900 flock /tmp/minecraft-agent-gradle.lock ./gradlew -Dorg.gradle.jvmargs=-Xmx2g :v1_8_8-spigot:runSmoke -PserverJar=<jar>
flock /tmp/minecraft-agent-gradle.lock ./gradlew -Dorg.gradle.jvmargs=-Xmx2g :common:benchmarkRuns -Pcourses=<folder>
timeout 1800 flock /tmp/minecraft-agent-gradle.lock ./gradlew -Dorg.gradle.jvmargs=-Xmx2g :v26_4_1-paper:benchmarkWalking
```

- `build` runs the unit tests, the ABI check (`api/*.api`), `checkLicenseHeaders`, `checkGameClasses` and
  `checkClientClasses`.
- `:common:test --tests '*HitRateTest' -i` prints how many arrows hit players who run, strafe, jump and bridge, by
  distance and with fixed seeds.
- `runSmoke` builds a course on a flat 1.8.8 world, logs one `SMOKE PASS`/`SMOKE FAIL` line per check and stops the
  server; count those lines.
- `benchmarkRuns` runs every course of a folder (as `common/src/test/resources/courses`) and prints the ticks against
  the human record and the last time. `-Pbudget=<ticks>` and `-Pseed=<n>` make the same runs on any machine,
  `-Pevery=<n>` takes every n-th course. `-PmaxFall=<blocks>` is for records from servers without fall damage.
- `benchmarkWalking` walks bots on Paper servers, on Kotlin and with the library in turn, and prints what a tick costs.
  `-Prounds=1` and `-Ponly=start,walking-20` shorten it; nothing else may run meanwhile.
- Game clients and servers run with `-Xmx2g` (set by the build) and a hard timeout; `runClientGameTest` has a
  10 minute Gradle timeout (`-PgameTestTimeoutMinutes` for a whole local run). Kill leftovers afterwards (`ps`,
  check `/proc/<pid>/cwd`).
- Never start a client while another `runClientGameTest`/`fabric.client.gametest` process from another directory
  runs; wait for it.
- Game tests: register each in `v26_4_1/fabric/src/gametest/resources/fabric.mod.json`, with
  `net.ccbluex.gametest.harness.ResultsGameTest` last. `-PgameTestOnly=WalkSneak,WalkSwim` runs only those. Server
  tests run with `GAMETEST_SERVER_ADDRESS` and `GAMETEST_SERVER_ANTICHEAT`. The server is on 26.3, the client joins it
  through ViaFabricPlus (`ServerVersion`). Count the `✓`/`✗` lines or read the
  `N passed, M failed` summary (`ResultsGameTest` prints them); the exit status alone proves nothing.
  They walk with the native library; `JAVA_TOOL_OPTIONS=-Dnet.ccbluex.agent.native=none` runs them on Kotlin alone.
  `-PparkourRuns=50` repeats every parkour course and logs its falls as `SOAK` lines; `-PparkourLoad=8` slows the client.
  `-PgameTestLitematica` runs them with Litematica installed (it is `compileOnly` otherwise, loaded only when present).
- Kotlin and Fabric Language Kotlin follow LiquidBounce's `gradle/libs.versions.toml`; LiquidBounce consumes the
  published modules. `publish` takes `-PmavenUrl`, `-PmavenUsername`, `-PmavenPassword`; `publishToMavenLocal`
  serves local builds of projects using the library.

Rust, in `native/` (and in `native/azalea/`, a workspace of its own):

```sh
cargo fmt --check && cargo clippy --workspace --all-targets -- -D warnings && cargo test
PROPTEST_CASES=100000 cargo test --release plain   # after a change to the tick
cargo bench   # `--bench follow` is the cost of one walked tick
cargo run --release --features testing --example duels -- 200   # fights, same checksum on any THREADS
cargo run --release --features testing --example arrows -- 200   # shots that hit, by distance
cargo test --all-features field   # the shader; mesa-vulkan-drivers is enough
cargo run --release --features gpu --example fields   # times of both field backends; --software allows lavapipe
MINECRAFT_SERVER=<jar> cargo test --release --lib -- --ignored --nocapture --test-threads 1   # in native/azalea
ROUNDS=10   # for the tests in games, else 2; at the normal TICK_RATE
MINECRAFT_SERVER=<paper.jar> MINECRAFT_ANTICHEAT=<grim.jar> ...   # a test fails on an alert
SWARM_SIZE=200 SWARM_OF=azalea   # for a_swarm_walks: more bots, or azalea's own pathfinder
WALK_RECORDS=<folder> ./gradlew :common:test --tests '*RouteRecordsTest*' --rerun   # testdata/walk-*.txt
flock /tmp/minecraft-agent-gradle.lock ./gradlew -Dorg.gradle.jvmargs=-Xmx2g :v26_4_1-adapter:test --tests '*natives*'
```

## Code rules

Scope:
1. Stay inside the ask, one concern per pull request. Write the least code that solves it: search first and extend what
   is there (a parameter, an overload, an extension in the file that owns the type), and delete what the change makes
   obsolete. No abstraction, option or helper "for later".
2. A function lives on the type it works on, not in the feature that needed it first: one on a `Vec3` or an `AABB` in
   `math`, one on a `BlockState` in `world.block`. A block written a second time becomes a function on the type it
   builds, a near miss of an existing function becomes a parameter of it.
3. Before calling a change done, read its diff for every new function and copied block, and search for each by name and
   by formula.
4. A feature spreads over the packages its parts belong to (`pathfinder`, `navigation`, `simulation`, `skills`). One
   file or package holding everything a feature touched is a dump. One concept per file; a file over about 400 lines is
   split.
5. Nothing personal or environment-specific hardcoded (paths, hosts, account names).

Names:
1. They say what a thing is: `walk.Moves`, not `WalkMoves`. The package already names the feature, so no feature glued
   onto a role word (`<Feature>Client`, `<Feature>Settings`) and no prefix a whole package shares. Where the plain name
   is a Minecraft class, the qualifier goes first, as in Mojang's `WalkNodeEvaluator`: `WalkAbilities`, not
   `walk.Abilities`.
2. They follow Mojang's mappings: the game's words (`level`, `xRot`/`yRot`, `deltaMovement`, `onGround`) and its
   grammar: a class is the thing, a method a plain verb or state question (`tick()`, `isDone()`, `canUse()`), a boolean
   starts with `is`, `has`, `can` or `should`, a field is a short noun. What is ticked and steers a part is a `Control`,
   never a person doing a job: `AimControl`, not `Archer`. Never an existing Minecraft class name for something else.
3. No near-synonyms around one concept (`TeleportRoute`, `TeleportPlan`, `TeleportTrip`); when variants share a shape,
   write it once and let each supply its part.
4. No `resolve`: name a lookup after what it returns.

Style:
1. Sealed interfaces with exhaustive `when` for moves, steps, phases and events. Value classes for units and ids, data
   classes with defaults for options. No `!!`, no `lateinit` in the API.
2. Game modes (`skills.games`) read top to bottom as suspend code on a `net.ccbluex.agent.tick.TickScope` (waits:
   `waitTicks`, `tickConditional`, `tickUntil`; guards: `requires`, `unchanged`).
3. A value the game defines comes from the game through the adapter (an attribute, an item component, a block state, a
   registry), never from a literal or a constant of our own. Look it up in the decompiled game before writing a number.
4. No named constant for a value of our own that nobody tunes: used once, it is a literal where it is used. A constant
   is for a value more than one place must agree on, or a real tuning point.
5. Fix what detekt finds by splitting the function or file. `@Suppress` only where splitting makes it worse.
6. Import classes instead of writing qualified names; alias on a clash.
7. Comments only for what the code cannot say. KDoc on three lines with the text on the middle one, never `/** text */`.
8. The README lists every library module.

Rust:
1. The tick equals the game's to the last bit: its order of operations, float widths and `-0.0`. No `mul_add`, no fast
   math. `PlayerStateTest` compares with the game without tolerance, `runSmoke` with a 1.8.8 server.
2. `fast.rs` is a short cut for plain blocks; a property test holds it to the general tick.
3. A tick allocates nothing and never panics, whatever a host passes.
4. `foo/mod.rs` modules; tests in `src/tests/`, mirroring the module path; imports at the top.

Stable API:
1. Explicit API mode. Only entry types are public; the rest is `internal`.
2. ABI dumps (`api/*.api`) are checked on every build. Changing a dump is a version decision.
3. SemVer. Breaking changes need a major version; removals are deprecated for one minor first.
4. The game modes in `skills.games` (not `GameMode` itself) are `@ExperimentalAgentApi`: they change while the bots
   get better. `@InternalAgentApi` is for library modules only (they opt in in `agent.publish`); ABI dumps skip it.
5. Callable from Java: every feature has a plain call or callback form (`Navigator.moveTo(goal, radius, Consumer)`,
   `TickScope.tick()`); suspend functions (`Navigator.walkTo`) are a Kotlin layer over them. Kotlin function types
   only there and in `@InternalAgentApi`.
6. Bots report routes, steps, stuck spots, phases and decisions through a listener API, so the library knows
   nothing about the tools that record them.

## AI provenance

Every class, object, interface, enum or top-level function written by an AI model carries
`@agent <model>` as the last KDoc tag. The agent writing or changing the code adds it, naming
its own model.

- One model wrote it: the tag goes on the declaration.
- Another model later changes a function's logic: that function gets its own `@agent`.
  Renames, imports, formatting and moves don't count.
- Several models changed it: one tag per model, oldest first.
- No other KDoc: `/** @agent claude-opus-5-5 */` on its own.
- Model id as the provider names it, without the provider prefix: `claude-opus-5-5`, `gpt-5.6-sol`.
- Code people wrote, with AI only as assistance, gets no tag. Tags move with the code.
- Code taken from elsewhere keeps the tags of who wrote it there: people's code none, an agent's code that
  agent's model. Rewriting its logic adds your own model.

[agent-usage](https://github.com/1zun4/agent-usage) (v1.1.0, run in CI) checks the tags and `.agent-usage/`. Every
commit made with an AI model records its usage. The README card comes from the Pages workflow, which also counts the
related private repositories named in the `AGENT_USAGE_RELATED` secret; never name them in this repository.

```sh
curl -fsSLo /tmp/agent-usage https://raw.githubusercontent.com/1zun4/agent-usage/v1.1.0/agent-usage
python3 /tmp/agent-usage record <session log or folder> --from <first call of the change> --change "<commit subject>"
python3 /tmp/agent-usage check
```

`check` fails on an `@agent` tag that is not the last KDoc tag or not in `name-version` form, on a tagged model
without a usage file, and on an edited or deleted usage file.

## Also

- Commit bodies (README "Commits"): only when the subject leaves the next reader guessing, and only the scenario: no
  servers, times, runs or accounts.
- Game and network specific code (minigame plugins, servers) stays in the host; this repo is the base library.
- Game facts a skill needs, such as crops, animals, tags or menus, are neutral types in `world` (kinds, interfaces,
  tag ids) that the adapter fills; skills never test a game class.
- The bot never clicks, digs or hits through blocks unless `Options.canClickThroughBlocks`: `NavigationContext` is the
  one place that checks (`BlockSight.pick`), so new block actions go through it.
- Every change by an AI model adds its own file to `.agent-usage/`. Never edit an existing one.
- Every source file starts with the Minecraft Agent license header (copy it from any file; `checkLicenseHeaders`
  fails without it). Code taken from LiquidBounce links its original in its KDoc with a GitHub permalink:
  `From LiquidBounce: [File.kt](https://github.com/CCBlueX/LiquidBounce/blob/<sha>/<path>#L1-L9)`, before the tags.
