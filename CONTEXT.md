# GeekPlay Domain Context

## Head Unit

A head unit is the Android host that owns projection resources and exposes vehicle hardware to
CarPlay or CarLife.

### HeadUnitProfile

`HeadUnitProfile` is the immutable description of one supported head-unit configuration. It owns
only stable facts:

- manufacturer;
- platform architecture;
- vehicle model;
- system family;
- display geometry and orientation;
- hardware features, calibration, and default policy.

A Profile never stores implementation class names, Android package names, Binder transaction
numbers, current radio state, or user preferences.

### Runtime Evidence

Runtime evidence is collected from the current device, including trusted system packages, public
Android capabilities, Binder availability, and framework method signatures. Evidence is evaluated
at process start and again by an Adapter before a privileged operation when liveness matters.

Runtime evidence is not persisted as user configuration.

### Resolved Head Unit

A resolved head unit combines one `HeadUnitProfile` with independently proven runtime
capabilities. Profile matching and capability proof are separate:

- identity selects the Profile;
- evidence enables only the capabilities it proves;
- missing or untrusted evidence cannot enable an OEM capability;
- unknown devices resolve to the standard Android Profile.

### Composition Root

The App Composition Root converts the resolved head unit into concrete Bluetooth, network,
controller-maintenance, media, and vehicle-input Adapters. This is the only place where platform
implementation types are selected.

Profiles describe facts. They never select Adapters.

## Vehicle Semantics

OEM signals are translated into narrow, strongly typed vehicle semantics in `vehicle-domain`.
CarPlay and CarLife own their respective mappings from those semantics to protocol messages.

Generic event buses and runtime plugin registries are not part of the architecture.

`VehicleStatusSource` exposes only fresh, typed vehicle readings. Polling, cache age, CAN group
layout, Binder transactions, and model-specific decoding stay inside the model Adapter. CarPlay
owns the mapping from those readings to iAP2 VehicleStatus messages.

`DaytimeRunningLightController` exposes the persistent light preference and typed control
availability. The model Adapter owns power-state gating, command encoding, and readback
verification; UI code submits commands and never sees raw vehicle power values.

## Projection Audio

`NavigationAudioPolicy` is shared user intent for CarPlay and CarLife. It has three modes:
`MIX` (no ducking), `SOFTWARE` (GeekPlay lowers media from the protocol's duck signal), and
`HARDWARE` (the vehicle mixer lowers media). It is persisted once in `ProductSettings.audio`;
protocol-specific settings must not duplicate it.

A `NavigationAudioAdapter` applies that intent to one head-unit platform and produces the Android
audio route used for the lifetime of a projection session:

- the standard Android Adapter supports `MIX`/`SOFTWARE` and falls back from `HARDWARE` to `SOFTWARE`;
- an OEM Adapter may additionally synchronize a proven platform setting;
- selecting an OEM Adapter requires both an exact Profile feature and trusted runtime evidence;
- an OEM apply failure is typed and visible, never a silent mid-session fallback.

Protocols own navigation-stream lifecycle. They do not know OEM setting keys, Android stream
numbers, or platform package names.

## Display Orientation

CarPlay display orientation is part of the negotiated projection display contract. A landscape
or portrait change performs a bounded CarPlay/AirPlay reconnect so the phone can encode the
new rectangular resolution using the most reliable hardware-decoder path.

- Rotation never changes projection-protocol ownership.
- The UI must expose the reconnect stage instead of appearing frozen.
- Video, audio, touch, media controls, and vehicle inputs are restored after the replacement
  session becomes active.
- Square canvases and in-place view-area switching are not used.
- Rotation validation records rotation-to-first-frame time and rejects reconnect loops, leaked
  sessions, or lost audio/touch state. A single intentional reconnect is not itself a failure.

## Data Flow

```text
Android and OEM evidence
    -> HeadUnitProfile resolution
    -> runtime capability proof
    -> App Composition Root
    -> platform and model Adapters
    -> ProjectionApplication
    -> CarPlay or CarLife session
```

## Extension Rules

- A new model on an existing platform adds a Profile; it adds model-specific Adapters only for
  separately verified behavior that the shared platform Module cannot provide.
- A new system variant on an existing model adds a Profile only when its stable facts or defaults
  differ.
- A new platform architecture adds an isolated platform Module and one explicit Composition Root
  branch.
- Shared manufacturer behavior belongs to the manufacturer platform Module, not to a model
  Profile.
- Model-specific Binder, RPC, or calibration knowledge stays in the model Adapter.
- Public Android behavior remains the fallback when OEM evidence is absent.
- An OEM Adapter never silently switches to a different implementation after it starts owning a
  resource.
