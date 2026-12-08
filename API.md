# GTMB Community API

External integrations depend on `com.miaokatze.gtmb.api`. Current GTMB and required `MIAOKATZE-Core` versions are declared in `gradle.properties` (`RELEASE_VERSION`, `miaokatzeCoreVersion`).

## Core Boundaries
- `GTMBApi.getExtensionContractVersion()` returns the extension contract version (`GTMBExtensions.CONTRACT_VERSION`).
- Public API exposes structure sources, declarations, transforms, capture/placement hooks, resource containers, snapshots, and static client rendering—never `HologramSession`, `HologramWorkspace`, `HologramEditState`, or mutable world transactions.
- Registrations return `GTMBExtensions.Registration` (`AutoCloseable`, backed by `MIAOKATZE-Core`'s `ExtensionCatalog`). IDs must be unique lowercase namespaced IDs (`modid:name`); duplicates fail; `close()` removes only its own entry; `GTMBExtensions.descriptors()` returns an immutable snapshot in registration order.

## Extension Surfaces (`com.miaokatze.gtmb.api`)
| Entry | Purpose |
| --- | --- |
| `StructureSources` | `register(id, controllerClass, Source)` / `registerContextual(id, controllerClass, ContextualSource)` (`NEW_TEMPLATE` vs `LIVE_SNAPSHOT`, exact class match) |
| `Declarations` | `registerReader(id, wrapperClass, reader)` — maps wrapper elements to backing declarations; registration/close bumps reader generation and invalidates cached interpretations |
| `MaterialVariants` | Exact block/item variant damage mapping for material accounting |
| `BlockTransforms` / `CutTransforms` | Pure metadata/NBT rotation and cut pose transforms |
| `NativeCapture` / `NativePlacement` | Reviewed TileEntity/conduit capture and placement payload/material accounting |
| `ResourceContainers` | Exact `long` fluid quantity/identity extraction from container NBT |
| `GTMBExtensions.nativeDisplay` | Type-only `Predicate<TileEntity>` family gate |
| `ClientRendering` | Client-init-only static renderer & tile/multipart preview factories |
| `BlueprintSnapshots` | Immutable snapshot inspection and namespaced NBT reports |
