# Projection architecture

## Product model

People connect a phone to a display, not an implementation module. The primary screen must answer:

1. Which phone or incoming connection can I use?
2. What can I do now?
3. What is happening, and what should I do if it fails?

Protocol, connection method, vehicle integration, and interface style are separate choices.
A protocol can offer several connection methods with different initiation semantics:

| Connection | User action | Initiator |
| --- | --- | --- |
| Wireless CarPlay | Select a paired device and connect | Head unit bootstrap |
| CarLife Wi-Fi Direct | Select a device and connect | Head unit bootstrap |
| CarLife hotspot | Prepare the network and wait for the phone | Phone discovery |
| USB | Attach an unlocked phone | USB attach routing |

Passive discovery does not require selecting a remembered device. A remembered identity must not
be assigned to a different phone that announces itself. An available Bluetooth phone is not proof
that it implements a particular projection protocol.

Product identity is immutable composition data, not a persisted setting or shared brand singleton.
The application root supplies one validated `ProductIdentity`; UI accessibility and chrome,
CarPlay accessory/AirPlay identity and CarLife network provisioning consume that same value through
typed inputs. A protocol or UI pack can therefore be reused by another product without importing
GeekPlay constants, while vehicle-facing identity settings remain protocol-owned. Fresh-install
CarPlay identity defaults are compiled from that product identity and exact vehicle presentation
facts; low-level protocol models retain only neutral Android/head-unit defaults.

Connection failures use a protocol-neutral `ProjectionProblem` with a stable diagnostic code,
category, retryability and optional typed `RequiredUserAction`. UI localizes that semantic action
(`UNLOCK_PHONE`, `GRANT_PERMISSION`, `OPEN_PHONE_APP`, and so on); protocol/controller diagnostic
strings are not used as product routing or as the primary next-step model.

## Three independent extension axes

### Protocol integrations

`projection-model` describes protocol identities, connection offers and start decisions. It has
no dependency on Android framework classes, UI resources, vendor adapters or protocol engines.
Its current Android-library packaging shares the existing build toolchain; its Kotlin contracts
are platform independent.

The protocol contract separates:

- **Descriptor:** stable protocol ID, localized presentation metadata and supported method IDs.
- **Discovery:** bounded, cancellable collection of offers and prerequisites.
- **Plan compiler:** validates typed protocol settings, vehicle capabilities and the selected offer.
- **Session factory:** acquires protocol-specific resources under the application's session lease.
- **Session:** owns authentication, transport, media, recovery and protocol-specific state.
- **Presentation port:** surfaces and input, without UI implementation references.

Integrations are registered explicitly in the application composition root. This is a build-time
catalog, not dynamic class loading, a universal adapter or an event bus. Shared application code
dispatches by stable identity; protocol implementations keep their own typed settings and commands.
Opaque target IDs are scoped to a connection method and are resolved only by that integration.
The generic catalog is exercised with 50 synthetic protocol aggregates, including multiple exact
methods, without adding a central protocol enum or dispatch branch.

There is one immutable `HostProtocolIntegration` per shipped protocol at the Android composition
root. It names its required host lifecycle owner and optional auto-start, typed-settings and
settings-UI components directly. Construction rejects mismatched protocol identities, a settings UI
without a typed settings owner, an auto-start method not declared by the protocol and duplicate
protocol registrations. This explicit aggregate replaces a heterogeneous facet bag: consumers do
not discover behavior by runtime class tokens, and adding a protocol cannot silently omit its
required host lifecycle owner. Process runtime registrations are independently type-checked against
the same immutable protocol-ID set after Android platform composition; they cannot introduce a new
protocol or mutate host composition.

Each shipped vertical builds its complete host aggregate in one protocol-owned factory
(`carPlayHostProtocolIntegration` or `carLifeHostProtocolIntegration`). The root catalog is only
the explicit ordered list of those aggregates; it does not contain CarPlay/CarLife method IDs,
availability rules, USB matching, discovery construction, auto-start policy or presentation copy.
Concrete shipped-protocol copy is packaged with the Android application composition resources,
not with the reusable `ui-host` renderer. UI contract tests use semantic capability text instead
of importing those shipped resource IDs back into the generic renderer module.
Each aggregate also declares its fresh-install method. Product defaults are compiled from the
ordered protocol and UI catalogs, rather than repeating shipped IDs in a settings-default factory.

The application now has a protocol-neutral runtime ownership seam:

- `projection-runtime` owns protocol-neutral runtime keys, catalog validation, session identity,
  lifecycle/close results and the single exclusive-operation owner. `projection-application`
  consumes those primitives for current start/stop/recovery orchestration.
- `ProjectionRuntimeCatalog` rejects duplicate registrations and resolves stable `ProtocolId`s.
  Each registration carries a typed request/session key and is constructed by its protocol vertical;
  product orchestration asks the catalog with that key and no longer casts protocol sessions after
  creation.
- `ProjectionSession` gives the single-session owner only identity, lifecycle, vehicle input
  and bounded teardown operations. Protocol verticals translate their detailed callbacks and
  failures into that narrow lifecycle boundary; application ownership does not implement
  `CarPlaySessionObserver` or `CarLifeSessionObserver`.
- `ProjectionSessionView<Presentation, Observer>` is an optional typed capability for protocols
  that support host reattachment. It preserves each protocol's presentation contract while the
  exclusive owner stores only one generic `ProjectionSession`.
- Factory construction occurs only after the serialized owner is known to be idle, so a rejected
  start cannot acquire protocol resources.
- A synthetic third protocol verifies start, input binding, stale-handle rejection and asynchronous
  teardown without adding an application protocol enum branch.
- The runtime catalog, session port, identity/lifecycle results and `SingleSessionOwner` have one
  implementation in `projection-runtime`; product recovery orchestration imports those primitives
  instead of maintaining a second owner implementation. Conformance lives with the product
  runtime/recovery orchestration that consumes these primitives.
- `ProjectionApplication` no longer owns an Android-context factory or secretly composes CarPlay
  and CarLife. The app composition root must supply the explicit runtime catalog and protocol
  resources; recovery orchestration cannot manufacture protocol sessions on its own.
- The `projection-application` production dependency graph is protocol-free. CarPlay and CarLife
  own their typed start/attach/reconcile/recovery facades, while the app composition root owns the
  shipped runtime-catalog assembly.

CarPlay and CarLife ordinary starts and recovery reconnects both create their sessions through the
typed runtime catalog. Their typed presentation and reconcile facades remain protocol-specific by
design; multi-touch/display renegotiation and coordinate-touch presentation ports are not collapsed
into a universal adapter. Product recovery consumes only the protocol-neutral controller-failure
signal compiled by each vertical.

The Android host presentation boundary now lives in `projection-presentation-android`. `HostPointerFrame` captures an
immutable content-local pointer snapshot, so no `MotionEvent` instance crosses that boundary.
Protocol adapters may still map its typed action to Android action constants internally.
CarPlay translates that snapshot into at most two normalized AirPlay contacts; CarLife retains its
single-contact pixel-coordinate wire contract. Optional night-mode and in-place display-update
capabilities are separate narrow interfaces rather than mandatory methods on every protocol.
`HostProtocolPresentationMountController` validates build-time registrations, owns one mounted
presentation and one Surface, restores the previous mount if replacement fails, and closes replaced
attachments exactly once. `ProjectionHostActivity` is now the only projection Activity. It resolves
an explicit protocol registration and delegates protocol-specific prerequisites, typed launch
plans, USB handling and observers to `CarPlayProtocolCoordinator` or
`CarLifeProtocolCoordinator`. Protocol coordinators have no Manifest identity. Cross-protocol
switching recreates the same canonical Activity class so Activity Result registrations are created
at the valid lifecycle point while the prior coordinator is closed first.

Android media output consumes semantic `VideoStreamRole` and `AudioStreamRole` values through a
`MediaStreamRoleResolver`. CarPlay maps wire stream IDs 100/101/102/110/111 at its media boundary;
CarLife maps its video and audio metadata independently. Decoder thread selection, surface parking,
main-media buffering and navigation focus no longer infer protocol meaning from CarPlay numbers
inside the Android sink.

Protocol-neutral media contracts and Android execution now live in `media-runtime`: codec and
audio-format values, exclusive audio-payload leases, the semantic `MediaSink`, MediaCodec and
AudioTrack rendering, stream-role resolution, microphone capture primitives, main-media buffer
plans, codec-data parsing, media metrics and touch-dispatch metrics. AirPlay translates its wire
metadata into these contracts; CarLife and the Android sink no longer import AirPlay media types.
CarPlay microphone encryption, packet framing and uplink remain in the CarPlay vertical and are
injected through a narrow `MicrophoneUplinkFactory`, so the extraction does not move Apple behavior
into a generic utility module.

There is no generic `core` module. AirPlay, iAP2, MFi, Apple USB/NCM, CarPlay VPN,
CarPlay media-session integration and CarPlay orchestration are now physically owned by
`protocol-carplay`; their existing package names remain protocol-internal implementation
names, not a shared-module API. Build boundaries reject restoring a `:core` project, and CarLife,
platform-android, media-runtime and generic host modules have no dependency on the CarPlay
vertical.

`media-runtime` also contains no protocol wire IDs or protocol-named role resolvers. Each protocol
vertical compiles its own wire identities into `VideoStreamRole` / `AudioStreamRole` before using
the shared Android media sink; the sink requires an explicit resolver and has no CarPlay default.

The shared `BlockingDuplexByteStream` contract now lives in `transport-runtime`. CarPlay, CarLife,
Android RFCOMM and GKUI GOC use that narrow module without making CarLife depend on an Apple
transport primitive. iAP2, Lockdown, NCM and protocol framing remain in their owning vertical;
`transport-runtime` is not a generic protocol utility dump.

The Bluetooth adapter has no implicit endpoint and no protocol-named endpoint catalog. Every
discovery/connect request supplies an explicit standard service descriptor; protocol/host
registration selects it deliberately, so a future protocol cannot accidentally inherit iAP2
behavior.

The canonical Activity also owns the only UI mount controller, presentation mount controller,
vehicle-key adapter, settings transaction session and current product-settings controller for its
lifecycle. Coordinators derive typed settings from one immutable `ProductSettings` snapshot and
retain only protocol runtime state and protocol asset sidecars. Protocol registrations do not carry
an Activity class: launcher, USB, wireless auto-start and recovery always target
`ProjectionHostActivity`, then resolve the registered coordinator by `ProtocolId`.

Connection discovery and selected-target ownership now live in the application-scoped
`ConnectionDiscoveryController`. Providers and their persistence are implemented by their protocol
vertical and keyed by `ConnectionMethodKey`; app composition only assembles the provider list.
Snapshots contain bounded immutable targets, selected target, failure and refresh generation.
Cancellation, reload, controller close and newer refreshes invalidate late callbacks. The
store-owned `HostConnectionDiscoveryPresenter` is the single controller observer and maps all
method snapshots into one typed UI sidecar. Protocol coordinators submit refresh/select commands
and no longer duplicate another protocol's candidates or inspect its persistence record. Passive
hotspot methods have no device-discovery provider and therefore cannot acquire a phantom selected
target.

Protocol selection persistence uses the same open `ProtocolId` as the domain catalog. Exact
`ConnectionMethodId` preferences are stored in an immutable map keyed by protocol ID, and generic
method-enable overrides are keyed by `ConnectionMethodKey`. A future protocol ID and its methods can
round-trip without making that protocol executable. The homepage and settings derive their protocol
choices from current capability offers, while launch routing and auto-start refuse unavailable
future integrations.

Launcher, USB attach, wireless auto-start and explicit user start now carry
`ProjectionLaunchTarget(ConnectionMethodKey, trigger)`. USB routing produces exact `carplay/usb`
or `carlife/usb` targets; wireless auto-start only accepts the explicitly registered active
wireless method and never treats a passive hotspot as a dialable device. There is no central
projection-destination enum or protocol-name extra.

Recovery failure and plan sources use the same open `ProtocolId`. A platform recovery adapter, when
one is explicitly registered with redistributable payloads and verified runtime evidence, persists
the stable lowercase protocol ID and rejects missing, malformed or unsupported IDs instead of
guessing CarPlay. Boot resume resolves that ID through the explicit host protocol registration
catalog. The shipped GKUI integration does not register a controller-replacement adapter because
the available GOC candidate has no established redistribution terms.

Active wireless commands and candidate selection are method-scoped, not merely protocol-scoped.
`HostConnectionCommand.Start` carries an exact `ConnectionMethodKey`; its target is accepted only
when that same method currently offers it. This prevents two wireless methods of one protocol from
authorizing each other's devices. Transport summaries are presentation-only; startup authorization
always uses the exact registered method.

Connection-method kind is descriptor-owned fact. Product settings persist only the exact
`ConnectionMethodKey`; they neither infer USB/wireless semantics from an ID string nor invent a
generic wireless method when a protocol has no configured selection. Runtime and UI resolve kind
through the registered descriptor, while unavailable persisted protocols remain explicit data and
may be presented with a catalog-selected fallback without mutating the stored value.

Adding Android Auto, ICCOA or HiCar requires an actual integration and its conformance tests.
An extensible identity type does not make any of those protocols available.

Standard and OEM Bluetooth adapters consume a `WirelessBluetoothEndpoint` containing the
protocol-owned RFCOMM UUID and required peer evidence. They no longer switch on a central
CarPlay/CarLife service enum. The endpoint contract, public Android RFCOMM adapter and socket byte
stream now live in `platform-android`, so product, recovery and CarLife code no longer depend on the
Apple-heavy `core` module for Android Bluetooth. The GKUI adapter maps only its two proven endpoint
UUIDs to GOC services and rejects an unknown endpoint with a typed transport failure instead of
silently falling back.

### Manufacturer, platform and model

Vehicle identity is a tuple of manufacturer, platform architecture, model and system family.
Profiles describe immutable facts, calibration and defaults, not factory names.

- Manufacturer facts are shared data, not a manufacturer-wide privileged implementation.
- A platform module owns vendor APIs and resource restoration.
- Model profiles select applicable facts and calibration.
- Runtime evidence independently proves which capabilities are currently usable.
- Composition intersects declared capabilities with proven capabilities.
- Ambiguous profile matches are rejected rather than resolved by list order.
- Unknown hardware receives standard public Android capabilities.

`platform-host` defines the generic registration, plan and composed-adapter contracts.
`platform-gkui` and `platform-byd` own their complete resolver, registration and materialization
logic. The Android application composition root only lists their registration objects; it contains
no vendor detection, capability or materialization logic. Generic capability resolution must not
call a vendor integration directly or assume all OEM capabilities come from one platform. Adapters
expose narrow vehicle semantics such as steering input, navigation guidance and lighting control.
No protocol/UI × manufacturer × model class hierarchy is permitted.

Materialized ports are grouped by ownership and lifetime rather than accumulated in one flat
nullable dependency bag. `ProjectionPlatformPorts` owns network, Bluetooth, projection audio,
guidance and recovery ports. `VehiclePlatformPorts` owns vehicle input/output, diagnostics and
status ports. Standard Android and OEM registrations construct the same two explicit groups.

Platform selection is indexed rather than probe-based:

1. `HeadUnitBuildIdentity` captures the immutable Android `Build` fields once.
2. Its normalized brand and fingerprint namespace form a `HeadUnitPlatformRouteKey`.
3. `HeadUnitPlatformRouter` performs one map lookup and invokes only the selected registration.
4. The selected platform verifies trusted package/service evidence, resolves a normalized
   `HeadUnitIdentity`, and discovers only capabilities declared by that profile.
5. A missing route or failed trusted verification falls back directly to standard Android; another
   vendor resolver is never tried.

Route keys must be unique at router construction. They are candidate selectors, not proof that
private platform capabilities are safe to use.

Static vehicle facts now have an explicit hierarchical catalog:

- manufacturer, platform, model and exact firmware/variant registrations are separate data;
- system family is a platform fact and no longer acts as an artificial inheritance parent;
- scalar profile groups override in that fixed order and can explicitly clear nullable values;
- each semantic capability has exactly one ownership layer for a resolved variant;
- every variant requires a complete registered parent chain, and duplicate selectors are rejected;
- exact variant facts are materialized and cached only when that identity is selected; catalog
  construction does not compose every registered vehicle;
- the result is still an immutable `HeadUnitProfile`, so protocols and UI do not depend on hierarchy
  internals or implementation class names.

Shipped platform facts are repository-owned schema data in each platform module's
`src/main/head-unit-profiles.json`. `GenerateHeadUnitProfilesTask` validates schema version,
unknown fields, enum values, complete parent chains, duplicate exact identities and capability
ownership during the build, then emits the explicit Kotlin catalog consumed by that module.
Generated output stays under `build/` and is never committed. Runtime performs only indexed exact
lookup; it never scans JSON, reflects over classes or loads implementation names from profile data.
The validated manufacturer → platform → model → exact variant hierarchy is the single profile
abstraction.

The replacement product hierarchy is tested with ten manufacturers, five platforms per
manufacturer, twenty models per platform and two variants per model (2,000 exact variants).
Construction materializes none of them; exact resolution materializes and caches only the selected
variant. Existing platform registrations can move to this catalog independently while preserving
their verified selectors.

AMap standard navigation broadcast encoding is implemented by
`platform-android`'s `AmapStandardBroadcastNavigationGuidanceSink`. The adapter contains no GKUI,
model identity or vendor API; it only translates `NavigationGuidance` to
`AUTONAVI_STANDARD_BROADCAST_SEND`. The GKUI module owns the decision to inject this generic
adapter, while generic host composition only consumes the resulting `NavigationGuidanceSink` port
and otherwise falls back to `NoOpNavigationGuidanceSink`. No model-specific profile gate is
involved. GE13 firmware provides receiver-path evidence through
`ecarx.naviservice`, whose
`AmapBroadcastReceiver` forwards the broadcast into `DimInteraction`/`INaviInteraction`.

The first BYD registration is deliberately narrower: a 2024 Tang DiLink 5 centre-screen profile
based on DiPlay's documented 2560×1440 vehicle evidence. It contributes display/performance
defaults only and declares no HUD, instrument-cluster, ambient-light, ADB or private Binder
capability. Runtime selection requires BYD firmware evidence, a Tang model identity and DiLink 5;
other BYD models and generations remain on the public Android profile until separately verified.
The automatic initial UI/map appearance fields are separately attributed to DiPlay's tested 2023
Tang platform/controller-21 contribution and are protocol-safe for all head units; they do not
broaden the 2024 vehicle profile.

### UI presentations

Each UI provider owns its layout, navigation and palette. Product settings interaction policy is
shared and cannot be overridden by a UI pack. Shared presentation state contains user-oriented
summaries and actionable commands, never sockets, codecs, protocol session objects or vendor APIs.
Connection phase, typed problems and offers are the presentation sources of truth; there is no
parallel connection-step model.

UI persistence and lookup now use the open `HostUiId` value type rather than a central enum.
`HostUiCatalog` is an immutable explicit registration list, rejects duplicate IDs and has been
tested with 50 synthetic providers. `HostUiThemePack` is the narrow extension point for visual-only
UIs: it owns stable identity, accessibility identity and light/dark palette, while
`GeekPlayExperienceProvider` supplies the canonical hierarchy, commands and system-bar safety
policy. Fifty synthetic theme packs are composed through that one experience implementation, so
adding a visual brand cannot change connection, settings or window behavior. A syntactically valid
but currently unregistered ID is rejected rather than silently mounting another provider.

Both shipped providers now implement a directly usable connection homepage. GeekPlay and XcertPlay
share the pure `HostConnectionHomeModel` and typed commands but own separate view hierarchies,
navigation chrome, palettes and responsive layouts. Both dynamically render registered protocol
offers, require an offered device for active wireless methods, expose passive hotspot waiting,
show USB attach behavior and lock resource-changing choices while a session owns projection.

The implementation has one Android host lifecycle and an application presentation controller. Providers
are selected from a build-time UI catalog using stable IDs and a dropdown. Adding a UI must not
require editing protocol activities, protocol factories or platform adapters.

GeekPlay and XcertPlay registrations, shells, connection homes and settings hierarchies live in
explicit `ui-geekplay` and `ui-xcertplay` modules.
`host-ui-model` owns the Android-free immutable host state, connection commands and shared
Save/Cancel transaction. `ui-host` consumes that model and owns only shared Android renderers and
responsive components; a UI pack chooses a stable ID, palette and layout composition without
owning persistence or protocol objects. Architecture gates keep `host-ui-model` free of protocol,
UI-renderer, app and OEM dependencies, and prevent UI packs from depending on each other,
protocol implementations, OEM modules or the app composition root.
GeekPlay and XcertPlay own their concrete shell, waiting-home hierarchy and visual tokens;
`ui-host` exposes the reusable renderer primitives rather than containing either shipped UI's
concrete shell implementation.

Protocol settings are a fourth independent contribution surface rather than shared-page schema.
`HostProtocolSettingsContributionCatalog` is registered in the Android composition root from the
same explicit protocol registrations. Generic `ui-host` defines stable settings slots and control
primitives, but has no dependency on CarPlay's typed settings. `protocol-carplay-ui` translates
`CarPlaySettings` into a typed protocol-settings change and renders CarPlay-owned driving, location,
display, safe-area, audio, identity, diagnostics and advanced controls. GeekPlay and XcertPlay
consume those slots with their own navigation and apply policy. A synthetic third
protocol renders and changes display/audio settings in both providers without editing either
provider or a shared settings page. The contribution catalog rejects duplicate IDs and is tested
with 50 registrations.

Settings use one product/protocol draft pair owned by `HostSettingsController`. A provider declares
only whether accepted edits are persisted immediately or wait for explicit Save; it cannot own
persistence, restart or resource-ownership semantics. GeekPlay persists each valid edit while
keeping the settings transaction open, whereas XcertPlay keeps explicit Save/Cancel. Closing either
surface remains the boundary that evaluates accumulated runtime impact, remounts UI or restarts a
projection session when required. Changing UI must not silently change protocol or session
ownership.

`HostSettingsController` implements this transaction independently of Android Activities. It
keeps the opening baseline and current draft, owns persistence checkpoints,
preserves invalid drafts without silently normalizing them, and gives Save/Cancel/Close
deterministic semantics. Both current protocol hosts use the same transaction controller;
protocol-only assets such as safe-area artwork remain typed sidecars rather than entering the
generic settings model.

`HostUiMountController` owns the single mounted `HostUiShell`, preserves provider navigation on
remount and closes the replaced provider exactly once. `HostConnectionCommandController` owns the
shared start-command transaction: exact-method lookup, live offer/resource revalidation,
method-scoped target persistence and atomic production of the next connection preference. It
derives available network modes from the composed protocol registrations rather than accepting a
CarLife-specific mode list from every coordinator. The two protocol coordinators consume these
controllers behind the same canonical Activity.
`HostProtocolPresentationMountController` provides the corresponding single mounted protocol
presentation boundary.
The bounded Wi-Fi Direct reconnect lease is a physical platform resource, not a CarPlay session
object. `RetainedHeadUnitNetworkOwner` therefore lives in `platform-android`; CarPlay explicitly
retains a validated lease for its reconnect window, while any competing protocol crosses the same
release barrier before opening transport. Discovery, bootstrap and retry policies remain inside
their protocol verticals.

The canonical Activity mounts one protocol-neutral `HostStore`. It owns lifecycle dispatch while
the selected protocol coordinator remains a typed delegate; the Activity no longer treats a
protocol coordinator as the product-level state owner.
Cross-protocol selection is resolved by `HostProtocolRegistrationCatalog.resolveSwitch`. A
protocol coordinator provides only its own ID plus the selected projection settings; it never
names a peer protocol or constructs that peer's launch target.
Shared hotspot validation and projection-controller recovery copy are product semantics and use
protocol-neutral resource names; protocol coordinators do not import another protocol's settings
or recovery vocabulary.
The same store now owns the one `HostSettingsController`, so Save/Cancel transaction ownership is no
longer an Activity field or a protocol-coordinator concern.
It also owns the single product/protocol settings controller, projection application reference, vehicle
input adapter, discovery presenter, presentation mount controller and UI mount controller. The
Activity therefore contains lifecycle routing only; protocols receive shared host resources
through this one store.
Read-only head-unit diagnostics follow the same rule: one `HeadUnitDiagnosticsCoordinator` owns
collection, serialization and the last verified snapshot. Protocol coordinators only observe that
product state; switching protocol does not duplicate work or discard the latest diagnostics.
Projection-controller maintenance likewise exposes one product-owned snapshot and one guarded
restore command; protocol coordinators no longer mirror maintenance state or reimplement restore
eligibility.
The immutable `HostProtocolRegistrationCatalog` is likewise injected through `HostStore`; protocol
coordinators do not reach back into the global composition object to resolve methods, copy or
switch destinations.

`HostUiState` no longer carries a second free-form `stage` string beside the connection summary.
Both shipped renderers consume `HostConnectionUiState.status`; protocol coordinators may still
localize that status, but there is one presentation field and one connection phase for the home
experience.
Protocol-only actions are also open by protocol rather than a sealed union owned by the shared UI
model. `HostProtocolCommand` is an opaque protocol-ID-bearing marker; the CarPlay UI vertical owns
its artwork, safe-area and microphone command variants. Shared safe-area chrome receives semantic
callbacks in its editor state, so adding another protocol tool does not require editing
`host-ui-model`, GeekPlay or XcertPlay command branches.
Connection discovery is grouped in `HostConnectionDiscoveryUiState`, rather than flattening
candidates, selected targets and refreshing state into the session state. Connection capabilities
carry registration-compiled display copy and per-method network-mode metadata. The generic
GeekPlay/XcertPlay home and settings renderers therefore do not branch on shipped protocol or method
IDs; a new integration controls its labels, exact method selection and method-scoped network
options in its registration. They also carry method-specific connection help, so shared renderers
never infer iPhone/Android instructions from a generic wired/wireless kind. USB summaries are
assembled from each enabled protocol capability instead of hard-coded product or phone-family copy.
Protocol-only settings presentation is carried as opaque `HostProtocolSettingsUiState`. The
CarPlay UI vertical owns its concrete display, artwork, safe-area, codec and microphone fields;
generic UI packs consume only semantic editor callbacks and protocol-built item models. Adding
another protocol no longer expands a flat shared settings-state schema.
Protocol UI state also exposes a protocol-owned structure key: stable fields rebuild the settings
layout, while high-frequency values such as microphone level refresh through semantic item models
without UI packs casting to a shipped protocol type.
Manual-hotspot validation copy is one product-settings concern shared by every protocol and is
mapped by `ManualHotspotErrorPresenter`. This is an intentional shared abstraction over the same
typed network model, not a base protocol coordinator or generic protocol status presenter.
Projection-controller recovery phases are likewise product-wide semantics and are mapped by
`ProjectionRecoveryPresenter`. Protocol coordinators supply only protocol-specific stopping and
reconnecting copy, retain confirmation dialogs and issue their own typed reconnect command.
The product-wide confirmation dialog lifetime and duplicate-case suppression are owned by
`ProjectionRecoveryConfirmationController`; protocol coordinators provide localized copy and
typed confirm/decline callbacks.
The destructive “restore original projection controller” confirmation is similarly owned by
`ProjectionControllerRestoreConfirmationController`, with eligibility revalidated by the
product-level maintenance coordinator when the user confirms.
Vehicle-lighting settings, diagnostics and controller-maintenance UI snapshots are observed and
mapped once by the store-owned `HostSettingsSupportController`. Protocol coordinators receive the
same product support state and submit narrow commands without duplicating product-level observers.
The same product controller also executes shared maintenance commands such as opening Android
settings and refreshing diagnostics; protocol callbacks remain only for protocol-specific exit
and destructive-confirmation UX.
CarPlay's safe-area and artwork draft is owned by one protocol-private
`CarPlaySettingsAssets` transaction. It does not attempt to generalize assets for protocols that do
not have these concepts; the coordinator keeps editor navigation and rendering while the typed
sidecar owns baseline, draft comparison, persistence and rollback. The same provider apply policy
controls this typed sidecar: GeekPlay persists completed editor gestures and artwork choices
immediately, while XcertPlay retains its explicit asset Save/Cancel behavior.
Artwork decoding and the 180-pixel AirPlay limit remain in the CarPlay vertical; the Android host
coordinator supplies packaged bytes but does not implement bitmap validation or resizing.
`CarPlayAirPlayIconProvider` owns custom-icon persistence repair, optimized-byte writeback and the
packaged fallback. It remains a CarPlay launch-plan sidecar rather than a generic product asset
provider.
`CarPlayArtworkPickerController` owns the external image-picker/crop launcher lifetime and consumes
only cache-owned temporary drafts. Bitmap crop interaction remains in the CarPlay UI vertical.
`CarPlayLaunchRequestFactory` compiles host facts, the method-specific selected device and
CarPlay display/capability facts into one typed launch request. It does not decide launch timing,
start a session or own failure presentation.
The CarPlay host also uses one small, protocol-specific hotspot presenter for status folding and
localized summaries. It is not a cross-protocol state machine: CarLife retains its own network
status because its transport and initiation semantics differ.
The settings-only microphone recorder is another concrete CarPlay sidecar. Permission sequencing
stays in the existing CarPlay prerequisite controller; `CarPlayMicrophoneTest` owns only recorder
lifetime, bounded peak updates and failure state, and does not become a generic protocol tool
framework.
Measured display size, debounce, maximum-size persistence and square-canvas view-area updates are
owned by `CarPlayDisplayController`. It returns a typed change decision to the coordinator instead
of starting or reconciling sessions itself, and remains CarPlay-specific because other protocols
do not share its AirPlay view-area negotiation.
CarPlay's optional media-metrics timeline and overlay view are owned by
`CarPlayMediaMetricsOverlayController`. It preserves one monitor across host-shell remounts,
rebinds only the current CarPlay presentation and owns overlay sizing/visibility; it is not a
generic debug-overlay registry because its monitor and axes are AirPlay-specific.
CarPlay's host-side session attachment is owned by the concrete `CarPlaySessionController`. It
keeps one presentation mount, observer generation, aggregate screen-stream state and asynchronous
stop transaction while delegating the one resource lease to `ProjectionApplication`. Launch
eligibility, status copy, recovery UX and cross-protocol switching remain coordinator policy.
CarPlay's corner and three-finger settings gestures are recognized by
`CarPlaySettingsGestureController`, which returns typed forwarding/cancel/open decisions without
controlling protocol input or UI navigation. It remains separate from CarLife because their
gesture semantics and settings affordances are not identical.
CarPlay status-to-stage copy is translated by the immutable `CarPlayStatusPresenter`; hotspot
facts, retry/failure policy and sequencing stay in the coordinator. It is intentionally separate
from `CarLifeStatusPresenter` because their protocol phases and copy are not shared semantics.
CarLife's Android USB/AOA lifecycle is similarly isolated in `CarLifeUsbHostController`: it owns
permission broadcasts, attach/detach filtering, AOA re-enumeration and its bounded timeout. It
publishes typed callbacks to the CarLife coordinator but never owns a projection session, product
settings or UI navigation, and it is not generalized into a transport controller for other
protocols.
CarLife measured display state and orientation renegotiation decisions are owned by
`CarLifeDisplayController`. It reports a typed restart decision but does not stop or start a
session; unlike CarPlay's controller, it has no debounce, persisted maximum or in-place AirPlay
view-area behavior.
CarLife wireless request construction, remembered-device updates and discovery-record translation
are owned by `CarLifeWirelessLaunchRequestFactory`. It produces a typed protocol launch request but
does not decide launch eligibility or retain session ownership.
CarLife touch-sequence validity and its immediate three-finger settings trigger are owned by
`CarLifeTouchController`. It returns typed forward/consume/cancel-and-open decisions and neither
forwards protocol input nor navigates UI. It is not merged with CarPlay's materially different
directional gesture recognizer.
CarLife runtime status copy and video geometry are translated by the immutable
`CarLifeStatusPresenter`. Failure policy and session ownership remain in the coordinator, so this
is a presentation mapper rather than a second CarLife state machine.
CarLife throwable normalization, bounded diagnostic detail and typed problem presentation are
owned by `CarLifeFailurePresenter`. The coordinator only applies its typed output and performs the
explicit AOA timeout cleanup requested by that output.
CarLife's host-side session attachment is owned by the concrete `CarLifeSessionController`. It
serializes start/adopt/recovery attachment, observer generations, presentation mounting and one
asynchronous stop transaction. `ProjectionApplication` remains the only projection-resource
owner; the controller reports typed outcomes to the CarLife coordinator and does not own product
settings, launch eligibility, user-visible failure policy or cross-protocol composition.

Host integrations are immutable after composition; process runtime registrations are checked
against the same protocol-ID set without a late extension seam.

## State and resource ownership

The application owns a single session lease with a generation. Starting, stopping, recovery and
protocol switching are serialized commands. A delayed discovery callback or permission result
from an older generation cannot change the current state.

Discovery does not acquire projection ownership. Starting an offer revalidates availability,
target membership and ownership against current state; an enabled UI button is not authorization.
Only after validation does the application acquire a lease and invoke the chosen integration.
Failure releases acquired resources in reverse order. A new owner cannot start before the prior
owner's teardown is confirmed.

UI remounting attaches a new presentation to the same lease. Orientation changes may instead
perform a bounded reconnect to negotiate a rectangular resolution. Rotation does not change
protocol; progress and restoration of audio, video and input must be visible.

## Configuration

Target persistence separates product preferences from integration settings:

```text
product preferences: selected UI, language, shared audio intent
connection preferences: selected protocol/method and explicitly chosen target
protocol settings: namespaced, schema-versioned, typed by each integration
vehicle defaults: profile facts resolved before user overrides
runtime observations: never persisted as user preferences
```

Persistence accepts only product schema generation 2 and performs no partial decoding of another
schema. Missing or non-current data is replaced atomically by the current defaults.

Shared product settings are stored centrally. Each protocol vertical owns one immutable typed
settings value, current-format codec, private persistence namespace and protocol-only assets; for
example, `protocol-carplay` owns `CarPlaySettings`, its codec/schema, safe-area calibration, detected
display facts and custom artwork persistence. The host
composition root carries those values in a type-checked `ProtocolSettingsSnapshot` only to provide
one owned settings transaction. Immediate-persist providers checkpoint valid drafts without closing
that transaction, so final close still evaluates runtime impact from the opening baseline. It
neither interprets protocol field names nor stores weak Boolean/Int/String documents. Only the
current typed schema is decoded.

Network provisioning values use `ProjectionNetworkSettings`, but persistence is keyed by exact
`ConnectionMethodKey` under `method_network.<protocol>.<method>.*`. Protocol-specific bootstrap
options remain protocol-owned. Selecting or editing a CarLife hotspot therefore cannot silently
change a later CarPlay or Wi-Fi Direct plan.

## Acceptance and extension status

This design is implemented for the shipped CarPlay/CarLife integrations, GeekPlay/XcertPlay
providers and current vehicle registrations; it is not a claim that every future protocol or
vehicle platform is implemented. The branch has one canonical projection Activity and explicit
protocol coordinator, runtime, presentation, settings-contribution, UI and vehicle-platform
catalogs. Protocol and UI identities are not persisted as central enums. BYD and GKUI use
independent platform registrations with exact profile routing; unknown vehicles keep the standard
Android platform composition.

An added protocol supplies a descriptor, exact-method discovery/start policy, runtime session,
presentation adapter, typed settings codec and optional settings contribution. An added vehicle
supplies hierarchy data and, only when needed, an isolated platform adapter. An added UI supplies
one `HostUiProvider`. These axes do not create protocol × vehicle × UI subclasses or require a
universal adapter.

Every change requires targeted tests plus
`./gradlew test lint assembleDebug verifyArchitectureBoundaries`. Device acceptance
covers API 22 and available head units, both shipped UIs, portrait/landscape, connection failures,
audio/navigation coexistence, input recovery and installed APK SHA-256 equality. Simulated catalog
tests demonstrate extension behavior, not support for untested real vehicles or future protocols.

The root `verifyArchitectureBoundaries` task inspects project dependencies during Gradle
configuration and fails on forbidden model/runtime/UI/protocol edges. It is configuration-cache
safe and is part of the full verification gate; architectural dependency direction is therefore
enforced rather than documented only.

## Upstream review policy

The October 2026 xcertplay and DiPlay trees are treated as reference implementations, not drop-in
source directories. Accepted generic protocol fixes include app-scoped wired VPN routing and
automatic initial CarPlay UI/map appearance. The existing bounded Bluetooth-iAP2 handoff fallback,
vehicle-status path and live view-area primitives already cover related upstream work.

Web displays, Compose UI replacement, HUD/cluster output and DiPlay's local-ADB vehicle-control
stack are intentionally excluded. BYD support starts with the narrow Tang centre-screen profile
above; private vehicle signals will be added only behind exact model and live-capability gates.
