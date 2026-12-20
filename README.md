# ArcCore

Small Paper plugin that owns the shared SQL pools, Redis connections, metrics,
schematics and visual packet admission used by RusCrafting plugins. Runtime name: **ArcCore**. Extracted from
[`ARC/arc-core-plugin`](https://github.com/alexey-va/ARC/tree/6cca762ace28950e107506661665c644c66dfb6c/arc-core-plugin)
without changing the provider lifecycle.

The reusable implementations live in [`arc-core`](https://github.com/alexey-va/arc-core).
This repository builds the deployable host independently of ARC. It does not
start a second metrics HTTP exporter; ARC keeps the existing registry/exporter
and attaches it to the shared metrics service.

## Operator commands

`/arccore admin` shows shared service availability, SQL connections, connected
Redis groups and pending schematic requests. It is available to online players
with `arccore.admin` (operators by default) and the local server console.
`arccore debug` is local-console only, including completion. It reports the
registered services, aggregate workload and active visual packet limits and
deferrals. It never opens a connection, pings a provider or reloads policy.

ArcCore 0.1.23 hosts `ArcSceneObservationService`, the additive
`ArcSceneEntityInfoService` and every `ArcScene*` contract from Core 2.7.72.
Explicit public entity/location sources, chunk listeners and entity information
use bounded Main-only callbacks and closeable leases. Entity information accepts
at most eight sources, 64 requested IDs/results and sixteen plain text fields
per entity. Sources validate live public actors against the requested bounds;
no private inventories, cargo, ownership or membership cross this surface.
Consumers keep these API classes, `PaperSceneObservationServiceProvider` and
`PaperSceneEntityInfoServiceProvider` out of their JARs.

## Shared visual packet budget

ArcCore registers stable service identities before consumers enable. Replaceable
visual traffic reports `STARTING` until policy publication. No default policy
bypasses preparation.

ArcCore installs one `PaperVisualPacketRuntime` before consumers enable. It
registers `ArcVisualPacketBudget` through Bukkit ServicesManager without requiring
ARC, PacketEvents or global `Tasks` initialization. Packet transports remain in
their consumer plugins and use the same budget; no consumer creates a fallback.
The reporter uses an ArcCore-owned scheduler and survives consumer shutdown.
ArcCore closes and unregisters the provider only on host shutdown.

`plugins/ArcCore/visual-packets.yml` is the canonical policy. If it is absent,
first startup copies an existing `plugins/ARC/modules/visual-packets.yml` verbatim;
otherwise it seeds the bundled defaults (32 Mbit/s server, 2 Mbit/s per viewer,
250 ms burst, 30 second logging interval, verbose logs enabled). The legacy file
is left untouched and is no longer consulted after migration. Existing host
files are never merged or overwritten. Invalid existing/imported policy fails
startup instead of silently changing operator limits.

Startup reads host configuration and installs providers sequentially before `onEnable`
returns. `ready()` remains available to consumers and is already complete after
successful installation. Full shutdown closes native admission before waiting for
accepted SQL/Redis work; it does not wait for another server tick.

ARC's `/arc reload` calls `ArcCoreServices.reloadVisualPacketConfigAsync()` on the
server thread to re-read and apply the host file synchronously. The existing future
reports success or failure before the call returns. Invalid or missing policy keeps active
limits; token balances, source counters and cleanup semantics are preserved.
Consumers read `ArcCoreServices.visualPackets.metricPoints()` and never close
that shared runtime. No consumer-local `Config` object crosses the host boundary.

The host JAR owns `ArcVisualPacketBudget`, `VisualPacketAdmission`,
`PaperVisualPacketRuntime` (including nested types), and the `MetricPoint` DTO.
Consumers exclude these bytes and load them from ArcCore. Only `MetricPoint` is
copied from `arc-core-metrics`; no second collector, Prometheus registry or
exporter is embedded. Upgrade ARC and ArcCore in one coordinated restart because
older ARC versions still attempt to install their own provider.

## Shared schematics

The host installs one `PaperSchematicServiceProvider` from
`arc-core-paper-schematics` and registers its `ArcSchematicService` contract
through Bukkit ServicesManager. Core reads schematics, transforms block states
and places native blocks without a WorldEdit or FAWE plugin. Consumers resolve
the service at use time and handle host shutdown or unavailable configuration.

Each consumer opens a library with an explicit root. For example, ArcBuilder
continues to use its configured `../ARC/schematics` catalogue. ArcCore does not
guess legacy paths, move files, walk a catalogue, or preload schematics during
startup. The shared implementation owns asynchronous retrieval, a bounded TTL
cache, worker admission and Paper placement tasks.

`plugins/ArcCore/schematics.yml` configures global cache memory/entry limits,
TTL, compressed and inflated file limits, volume limits, worker capacity and
Paper work per tick. Missing keys merge from the bundled defaults while existing
values and unknown keys remain. Invalid bounds fall back to the built-in
settings with a warning. Settings apply on the next server restart; ArcCore has
no reload command and consumers must not hot-replace its provider while work is
in flight. The host unregisters and closes the service when disabled.

The runtime JAR owns every `ArcSchematic*` API class and the schematic provider
implementation. Consumers compile against the shared API without shading either
family. WorldEdit and FAWE are neither required nor bundled.

## Legacy native dialogs

With ViaVersion and ViaBackwards enabled, ArcCore installs a small provider
adapter for the verified ViaBackwards 5.12.1 chest dialog emulator. The upstream
emulator retains each replaced dialog and can alternate forever between two
screens when the player closes them. The adapter clears that synthetic previous
dialog before delegating the native close, so Escape and server-side CLEAR
dismiss the chest view. Core's real Back navigation continues to send its chosen
screen; native clients and ordinary dialog transitions are unchanged.

This integration uses the upstream provider API and public storage setter; it
does not modify or bundle either Via plugin. It installs only over the default
provider, logs and preserves a foreign provider, and restores the original on
host shutdown only while still owning the registration. A different ViaBackwards
version needs a fresh compatibility check. Missing Via plugins leave the host
independent and the integration absent.

## Build and publish

Use JDK 25. GitHub Actions verifies the provider-host contract, runs lifecycle
tests, builds the production JAR and checks its class ownership. A successful
push to `main` publishes the exact tested artifact to the public Maven repository:

```text
ru.ruscrafting:ArcCore:0.1.33
https://repo.rus-crafting.ru/grocermc/
```

Change `pluginVersion` in `gradle.properties` for each artifact change. Published
coordinates are immutable; CI compares existing bytes and verifies anonymous
download checksums. Publication uses the repository secret
`REPOSILITE_PUBLISH_PASSWORD`. Pull requests test and package without publishing.

If only the Maven upload or readback times out, rerun the failed `publish`
job. For seven days it can reuse the exact archive from the successful
verification job. The download checks its digest. An expired archive
requires a new build.

The verification job uses the shared Paper 26.3 test profile. The
[workflow](.github/workflows/ci.yml) supplies `PAPER_TEST_INIT`.

```sh
./gradlew --init-script "$PAPER_TEST_INIT" --no-daemon --build-cache test shadowJar publishRuntimePluginPublicationToStagingRepository
python3 scripts/verify-artifact.py
python3 -m unittest discover -s scripts -p 'test_*.py'
```

Local verification does not stage or publish Maven artifacts; CI owns those steps.
For coordinated local library changes, opt into composite substitution:

```sh
./gradlew -ParcCoreDir=/absolute/path/to/arc-core test shadowJar
python3 ../arc-core/scripts/verify_consumer_architecture.py .
python3 scripts/verify-artifact.py --jar-only
```

Consumers use the pinned coordinate as `compileOnly`, and as `testImplementation`
when tests load the host. The runtime POM intentionally has no transitive
dependencies. Add `depend: [ArcCore]` to the consumer's plugin descriptor.

## Deploy independently

Download the JAR from the successful [Actions run](https://github.com/alexey-va/ArcCorePlugin/actions)
or the immutable Maven coordinate. Verify its SHA-256 against the run artifact.
From the existing `ruscrafting-ops` checkout:

```sh
./scripts/mc jar --no-restart --dry-run classic classic_survival parkour -- /absolute/path/ArcCore-0.1.33.jar
./scripts/mc jar --no-restart classic classic_survival parkour -- /absolute/path/ArcCore-0.1.33.jar
```

This updates only ArcCore. Activate through the normal notified/shared restart
workflow for the approved runtimes, then check plugin versions, shared service
diagnostics and startup logs. A runtime with deferred activation keeps its old
loaded version until its next authorized restart. First-time installation uses
the ops workflow's explicit `--install` option after dependency preflight.
