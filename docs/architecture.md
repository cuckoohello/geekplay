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
typed inputs. A protocol or host component can therefore be reused by another product without importing
GeekPlay constants, while vehicle-facing identity settings remain protocol-owned. Fresh-install
CarPlay identity defaults are compiled from that product identity and exact vehicle presentation
facts; low-level protocol models retain only neutral Android/head-unit defaults.

Connection failures use a protocol-neutral `ProjectionProblem` with a stable diagnostic code,
category, retryability and optional typed `RequiredUserAction`. UI localizes that semantic action
(`UNLOCK_PHONE`, `GRANT_PERMISSION`, `OPEN_PHONE_APP`, and so on); protocol/controller diagnostic
strings are not used as product routing or as the primary next-step model.

## Protocol and vehicle boundaries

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
  implementation in `projection-runtime`; product application orchestration imports those primitives
  instead of maintaining a second owner implementation. Conformance lives with the product
  runtime orchestration that consumes these primitives.
- `ProjectionApplication` no longer owns an Android-context factory or secretly composes CarPlay
  and CarLife. The app composition root must supply the explicit runtime catalog and protocol
  resources; application orchestration cannot manufacture protocol sessions on its own.
- The `projection-application` production dependency graph is protocol-free. CarPlay and CarLife
  own their typed start/attach/reconcile/recovery facades, while the app composition root owns the
  shipped runtime-catalog assembly.

CarPlay and CarLife ordinary starts and recovery reconnects both create their sessions through the
typed runtime catalog. Their typed presentation and reconcile facades remain protocol-specific by
design; multi-touch/display renegotiation and coordinate-touch presentation ports are not collapsed
into a universal adapter. Controller maintenance consumes only the protocol-owned failure kinds
and maintenance hooks registered by each vertical.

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

Android system media presentation is shared through `ProjectionMediaSessionService` in
`media-runtime`. Each protocol translates its metadata and PLAY/PAUSE/NEXT/PREVIOUS commands at
its own boundary. CarPlay retains iAP2 accumulation and artwork transfer identifiers;
`CarLifeMediaState` consumes media information, progress and phone-reported music status.
CarLife steering-wheel play/pause uses that reported state, not an optimistic local toggle.
Without a reported playback state, the toggle does not guess which command to send.
`LocationReportingObserver` in `vehicle-domain` likewise records explicit phone requests and
accepted GPS sends for both protocols; enabling location or prewarming the source is not proof
that location has been delivered to the phone.

Optional media diagnostics are shared by CarPlay and CarLife. `HostStore` owns one
`HostMediaMetricsController`, including the monitor, overlay visibility, sizing and shell-remount
lifetime. `HostMediaMetricsOverlayView` lives in `ui-host` and only reads immutable snapshots.
The active protocol presentation attaches the monitor to its video sink and main-media audio
output; retired presentations cannot replace or clear another presentation's monitor.
`AudioTrackMetrics` supplies the same local PCM-buffer and hardware-timestamp accounting to both
audio paths. Navigation and assistant audio remain separate and do not contribute to the
main-media audio readout. The FPS axis uses the shared target frame-rate setting, not AirPlay values.

Encoded video uses one `VideoPayload` ownership contract for both protocols. CarPlay decrypts
into size-classed storage retained by a stream-local pool (at most 16 MiB and 12 buffers per
bucket); CarLife wraps its already owned access units without another copy. Only `length` bytes
are valid, independent of storage capacity. The frame queue preserves TCP backpressure. A queued,
surface-held or codec-pending frame remains owned until it is copied into a MediaCodec input
buffer, rejected, or closed; queue and decoder shutdown return every outstanding payload.

CarPlay PCM microphone defaults select the longest 20/10/5 ms packet that fits one 1500-byte
link MTU. An explicit phone sample count remains exact; only a count exceeding the UDP payload
limit is rejected. Capture requests the negotiated rate through the public Android recorder and
retains the 16 kHz path when rate initialization fails. Reads cover one capture frame, while the
Opus RTP clock remains 48 kHz. No user-settings schema or extra audio-format menu is involved.

The iAP2 link and CSM queues each permit 1024 control messages while keeping their 1 MiB byte
limits. The intermediary link-engine event budget accommodates those bounded queues in a single
read burst. USBMUX TCP receive bytes are separately capped at 32 MiB per connection, allowing the
existing 16 MiB artwork limit plus framing and reader lag. Overflow fails and resets the reliable
stream rather than acknowledging or silently dropping undelivered bytes.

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
an Activity class: launcher, USB and wireless auto-start always target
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

Controller-maintenance plans use the same open `ProtocolId` and exact `ConnectionMethodKey`. A
platform maintenance backend persists the stable lowercase protocol ID and method while an
operation is in flight and rejects missing, malformed or unsupported values instead of guessing
CarPlay. There is no boot-time resume: inspecting a stable controller (read-only system, running
service) clears any stale operation state, and the restore path stays available while an
operation is pending. The shipped E01 GKUI adapter is enabled only for the exact vehicle Profile
plus a live `ExtraUtilsService` root bridge. It verifies the
fixed-hash bundled GOC payload, runs a temporary protocol validation and handoff before
installation, preserves an original backup, verifies read-only remount/service recovery, and
exposes a separately confirmed original-firmware restore.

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
stream now live in `platform-android`, so product, maintenance and CarLife code no longer depend on the
Apple-heavy `core` module for Android Bluetooth. The GKUI adapter maps only its two proven endpoint
UUIDs to GOC services and rejects an unknown endpoint with a typed transport failure instead of
silently falling back.

On E01, the exact profile and trusted system Bluetooth package select the GOC SPP backend;
they do not establish that a particular SPP connection will succeed. GKUI's `READY` result
allows discovery and connection to proceed without a separate service health check. The
actual connection reports transport failures. Add startup probing or fallback only if an
observed failure justifies it.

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

`vehicle-profiles` owns the shipped vehicle data and exact Android build matches. `platform-host`
defines the generic router, registration and plan contracts. The application composition root
supplies the catalog and lists the platform registrations. `platform-gkui` and `platform-byd`
receive an already matched profile, verify the runtime, and provide implementations; they do not
choose a vehicle profile. Adapters expose narrow vehicle semantics such as steering input,
navigation guidance and lighting control.
No protocol/UI × manufacturer × model class hierarchy is permitted.

Materialized ports are grouped by ownership and lifetime rather than accumulated in one flat
nullable dependency bag. `ProjectionPlatformPorts` owns network, Bluetooth, projection audio,
guidance and recovery ports. `VehiclePlatformPorts` owns vehicle input/output and
status ports. Standard Android and OEM registrations construct the same two explicit groups.

Platform selection is indexed rather than probe-based:

1. `HeadUnitBuildIdentity` captures the immutable Android `Build` fields once.
2. Its normalized brand and fingerprint namespace form a `HeadUnitPlatformRouteKey`.
3. `HeadUnitPlatformRouter` finds the exact static profile in the product catalog.
4. The router performs one map lookup to select a platform candidate and passes the matched
   profile to it. The platform supplies evidence for capabilities that need live verification;
   private services retain their own authenticity and interface-token checks.
5. A missing route or unavailable implementation uses standard Android ports while preserving
   the matched profile's identity and defaults, without enabling private capabilities. An unknown
   build uses the generic Android profile. No other vendor implementation is tried, and an
   unrelated OEM Bluetooth package is not a gate for the entire profile.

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

Shipped model facts live together in `vehicle-profiles/head-unit-profiles.json`.
`GenerateHeadUnitProfilesTask` validates schema version, unknown fields, enum values, parent
chains, overlapping build matches and capability ownership, then emits the typed catalog.
Generated output stays under `build/` and is never committed. Runtime checks the build against
the compiled selectors and looks up the matching profile by ID; it never parses JSON or loads
implementation names from profile data.
The validated manufacturer → platform → model → exact variant hierarchy is the single profile
abstraction. See [Adding a head unit](head-unit-integration.md) for the integration checklist.

The replacement product hierarchy is tested with ten manufacturers, five platforms per
manufacturer, twenty models per platform and two variants per model (2,000 exact variants).
Construction materializes none of them; exact resolution materializes and caches only the selected
variant. Platform registrations do not own copies of the catalog.

AMap standard navigation broadcast encoding is implemented by
`platform-android`'s `AmapStandardBroadcastNavigationGuidanceSink`. The adapter contains no GKUI,
model identity or vendor API; it only translates `NavigationGuidance` to
`AUTONAVI_STANDARD_BROADCAST_SEND`. The GKUI module owns the decision to inject this generic
adapter, while generic host composition only consumes the resulting `NavigationGuidanceSink` port.
E01 declares `HUD_NAVIGATION`; GKUI supplies the sink only for a profile that declares it. The
shared HUD setting controls whether either protocol uses that sink for a session. Without a sink,
the host hides the toggle and the protocols do not subscribe to HUD guidance. The model does not
name the AMap implementation.

E01's OEM navigation audio route uses Android AudioFocus to identify navigation on stream 10.
Its adapter supplies `MAY_DUCK` for `MIX` and `HARDWARE`; `SOFTWARE` does not request focus. The
common navigation focus switch permits the actual request while the stream is active, and focus
is released at its end. The audio policy switch sets `NAVI_MIX_SWITCH` to `0` for `MIX`/`SOFTWARE`
or `1` for `HARDWARE`. At session startup the adapter reapplies the persisted mode when the
system value differs; a matching value is not overwritten. The adapter reads back after a user
change; an unreadable or mismatched value does not confirm it. E01's `facts.audio` supplies default channels 9 for Siri/CarLife voice,
6 for CarPlay calls, and 10 for navigation, with all three public focus switches enabled.
The same typed `AudioOutputSettings` model flows through shared `audio_outputs` persistence,
both launch plans, sessions, and media outputs. Users can override channels (0 through 19) and
focus switches. Channel changes require a new renderer; focus-only edits apply live without
rewriting the mixing switch. There are no old audio-key migrations or channel-20 special cases.
Enabled speech requests transient focus on its playback stream; calls take priority over Siri. A held focus on E01 does not
mean music is being ducked. This exception applies to E01's OEM adapter, not the standard
Android audio route.

The first BYD registration is deliberately narrower: a 2024 Tang DiLink 5 centre-screen profile
based on DiPlay's documented 2560×1440 vehicle evidence. It contributes display/performance
defaults only and declares no HUD, instrument-cluster, ambient-light, ADB or private Binder
capability. Runtime selection requires BYD firmware evidence, a Tang model identity and DiLink 5;
other BYD models and generations remain on the public Android profile until separately verified.
The automatic initial UI/map appearance fields are separately attributed to DiPlay's tested 2023
Tang platform/controller-21 contribution and are protocol-safe for all head units; they do not
broaden the 2024 vehicle profile.

### GeekPlay presentation and settings

GeekPlay is the only interface. The connection home keeps side-by-side wired and wireless paths
on E01; settings keep the category, group, and detail panes. Appearance controls only the light or
dark palette. There is no UI identifier, provider catalog, theme-pack contract, or style-dependent
save policy. `GeekPlayUiMountController` owns one concrete shell and preserves navigation when
appearance changes. The host UI still consumes capabilities and typed commands, not runtimes.

The mounted coordinator supplies settings presentation for its own protocol, distinct from a
saved home preference and a USB session's transient destination. An idle home protocol change
remounts its host without starting projection. The protocol contribution remains the typed source
of settings that only its runtime understands; generic UI pages do not import CarPlay settings.

Connecting, stopping, and controller maintenance lock settings edits both visually and at the command
boundary. Disconnect and read-only status remain available. With projection active, ordinary host
appearance and navigation mixing can change; transport, calibration, and negotiated media settings
are edited while idle. Navigation mixing updates active media focus rather than tearing down the
projection session; a rejected live update leaves the previous setting in effect.

`HostSettingsController` implements this transaction independently of Android Activities. It
keeps the opening baseline and current draft, owns persistence checkpoints,
preserves invalid drafts without silently normalizing them, and gives Save/Cancel/Close
deterministic semantics. Both current protocol hosts use the same transaction controller.
Incomplete manual hotspot fields stay in the open draft; saving keeps the last valid hotspot
fields and persists unrelated edits. Starting a connection validates only that method's network.
Calibration is a protocol field in the document; image bytes remain a private binary asset.

`GeekPlayUiMountController` owns the single mounted `HostUiShell`, preserves navigation on
remount and closes the replaced shell exactly once. `HostConnectionCommandController` owns the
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
CarLife surfaces a failed network restore separately from session stop completion, so a restore
warning does not keep an ended session in the ownership slot.

CarLife authentication and content encryption are separate. The original statistics, device-info
and Boolean-result/ACK handshake remains a supported plaintext path. Peers that answer the HU
phone-proof challenge use the verified path; a failed proof cannot switch to the Boolean path.
Both paths share one session and the same media/transport implementation.

`CONTENT_ENCRYPTION=0` selects plaintext; `1` permits RSA/AES negotiation only when the HU also
supports it. An empty feature request or absent declaration keeps the original plaintext path.
After proof authentication, the HU ACK precedes the peer's feature list; no unsolicited `1`
is sent before that list. The RSA request is accepted only after a selected `1` was returned.
There is no timeout-based mode guess or brand/vehicle switch. The chosen mode is fixed
for the session; conflicting declarations fail with CL-205 rather than renegotiating live data.

The RSA-2048 key is session-local and discarded after the wrapped AES key is installed. Installing
the key does not enable encryption: the empty key ACK and encryption-enable confirmation remain
plaintext. After the phone's empty encryption-ready message, the HU sends `0x1806f` before encrypted
video initialization. Handshake replies await actual transport delivery, and application input
is not admitted until initialization replies have been sent and the session becomes active.
The phone's empty key confirmation may be unsealed or a single sealed AES block; only that exact
pending-key message is decoded before activation. Invalid/nonempty confirmations fail without a
plaintext parsing retry. No other packet activates or implicitly selects encryption.

`CarLifeHandshake` owns the cipher lifetime. Outbound bodies are encrypted before the transport
snapshots them, and inbound bodies are decrypted before protocol, navigation or media consumers.
Headers and per-channel ordering remain unchanged; command, touch and DATA use eight-byte inner
headers. Handshake replies await actual transport delivery, so a rejection is not lost during
close. Invalid proof uses CL-203; key/decryption failures use non-retryable CL-205 and never fall
back to treating ciphertext as plaintext. Empty keepalives carry no encrypted body in either mode.

The MD5 proof and AES/ECB/PKCS5 construction are wire-compatibility requirements, not hardware
certification or authenticated encryption. AES padding checks cannot detect every ciphertext
modification. There is no persistent CarLife key or additional user-settings toggle.
USB/Wi-Fi peer tests and an API 22 smoke check do not establish every phone component's real
audio/video compatibility; current phone and head-unit acceptance remains necessary.

The canonical Activity mounts one protocol-neutral `HostStore`. It owns lifecycle dispatch while
the selected protocol coordinator remains a typed delegate; the Activity no longer treats a
protocol coordinator as the product-level state owner.
Cross-protocol selection is resolved by `HostProtocolRegistrationCatalog.resolveSwitch`. A
protocol coordinator provides only its own ID plus the selected projection settings; it never
names a peer protocol or constructs that peer's launch target.
Shared hotspot validation and projection-controller maintenance copy are product semantics and use
protocol-neutral resource names; protocol coordinators do not import another protocol's settings
or maintenance vocabulary.
The same store now owns the one `HostSettingsController`, so Save/Cancel transaction ownership is no
longer an Activity field or a protocol-coordinator concern.
It also owns the single product/protocol settings controller, projection application reference, vehicle
input adapter, discovery presenter, presentation mount controller and UI mount controller. The
Activity therefore contains lifecycle routing only; protocols receive shared host resources
through this one store.
Projection-controller maintenance likewise exposes one product-owned snapshot plus guarded repair
and original-restore commands; protocol coordinators no longer mirror maintenance state or
reimplement destructive-operation eligibility.
The immutable `HostProtocolRegistrationCatalog` is likewise injected through `HostStore`; protocol
coordinators do not reach back into the global composition object to resolve methods, copy or
switch destinations.

`HostUiState` no longer carries a second free-form `stage` string beside the connection summary.
Both shipped renderers consume `HostConnectionUiState.status`; protocol coordinators may still
localize that status, but there is one presentation field and one connection phase for the home
experience.
Protocol-only actions are also open by protocol rather than a sealed union owned by the shared UI
model. `HostProtocolCommand` is an opaque protocol-ID-bearing marker; the CarPlay UI vertical owns
its artwork and safe-area command variants. Shared safe-area chrome receives semantic
callbacks in its editor state, so adding another protocol tool does not require editing
`host-ui-model` or GeekPlay command branches.
Connection discovery is grouped in `HostConnectionDiscoveryUiState`, rather than flattening
candidates, selected targets and refreshing state into the session state. Connection capabilities
carry registration-compiled display copy and per-method network-mode metadata. The generic
GeekPlay home and settings renderers therefore do not branch on shipped protocol or method
IDs; a new integration controls its labels, exact method selection and method-scoped network
options in its registration. They also carry method-specific connection help, so shared renderers
never infer iPhone/Android instructions from a generic wired/wireless kind. USB summaries are
assembled from each enabled protocol capability instead of hard-coded product or phone-family copy.
Protocol-only settings presentation is carried as opaque `HostProtocolSettingsUiState`. The
CarPlay UI vertical owns its concrete display, artwork, safe-area and codec fields;
the GeekPlay UI consumes only semantic editor callbacks and protocol-built item models. Adding
another protocol no longer expands a flat shared settings-state schema.
Protocol UI state also exposes a protocol-owned structure key: stable fields rebuild the settings
layout, while high-frequency values such as the shared microphone level refresh in place
without the UI casting to a shipped protocol type.
Manual-hotspot validation copy is one product-settings concern shared by every protocol and is
mapped by `ManualHotspotErrorPresenter`. This is an intentional shared abstraction over the same
typed network model, not a base protocol coordinator or generic protocol status presenter.
Projection-controller repair is owned by the product-level
`ProjectionControllerMaintenanceCoordinator` and the platform
`ProjectionControllerMaintenanceBackend`. The host connection UI renders the six-step repair
ladder. The home repair offer uses the phone-validated temporary handoff before the write; the
settings maintenance page uses the direct standard install path, requires only an idle
projection, and restarts the controller service without a phone link validation. The destructive
repair and “restore original projection controller” confirmations are owned by
`ProjectionControllerMaintenanceDialogController`, with eligibility revalidated by the
maintenance coordinator when the user confirms; the same controller follows the running
maintenance state in a non-cancelable progress dialog.
Vehicle-lighting settings and controller-maintenance UI snapshots are observed and
mapped once by the store-owned `HostSettingsSupportController`. Protocol coordinators receive the
same product support state and submit narrow commands without duplicating product-level observers.
The same product controller also executes shared maintenance commands such as opening Android
settings and inspecting the projection controller; protocol callbacks remain only for protocol-specific exit
and destructive-confirmation UX.
CarPlay's safe-area and artwork draft is owned by one protocol-private
`CarPlaySettingsAssets` transaction. It does not attempt to generalize assets for protocols that do
not have these concepts; the coordinator keeps editor navigation and rendering while the typed
sidecar owns the editor and artwork baseline. Calibration is saved through the settings document,
while the PNG stays in a private file.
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
The settings-only microphone recorder is shared. `HostStore` owns permission sequencing and one
`HostMicrophoneTest`, including recorder lifetime, bounded peak updates and failure state. Testing
is available only in idle settings and stops on page exit, save/cancel, connection or backgrounding.
`ProductSettings.audio.microphoneGainPercent` is the single 80-200 percent setting (default 100).
The test reads the draft; CarPlay and CarLife apply the saved value to their own uplinks when the
session is built. Changing the gain therefore rebuilds the session rather than pretending to be a
runtime update. There is no second CarPlay gain field or old-field migration path.
Measured display size, debounce and maximum-size persistence are owned by
`CarPlayDisplayController`. It returns a typed change decision to the coordinator instead of
starting or reconciling sessions itself. Every accepted orientation change creates a replacement
runtime so CarPlay renegotiates the exact rectangular display.
CarPlay's host-side session attachment is owned by the concrete `CarPlaySessionController`. It
keeps one presentation mount, observer generation, aggregate screen-stream state and asynchronous
stop transaction while delegating the one resource lease to `ProjectionApplication`. Launch
eligibility, status copy, recovery UX and cross-protocol switching remain coordinator policy.
`CarPlaySessionEventPresenter` consumes only callbacks already accepted by that controller and
applies their host-facing connection, hotspot, log, HOME and night-mode effects. It owns no
session, resource, retry loop or protocol state machine.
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
session; unlike CarPlay's controller, it has no debounce or persisted maximum.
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
`CarLifeSessionEventPresenter` is the corresponding narrow event-to-presentation boundary. It
applies accepted attachment, status, failure, geometry, log and stream callbacks through explicit
coordinator callbacks, without retaining session state or introducing a shared base presenter.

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

UI remounting attaches a new presentation to the same lease. Orientation changes perform a
bounded reconnect to negotiate the new rectangular resolution. Rotation does not change
protocol; progress and restoration of audio, video and input must be visible.

Explicit disconnect from the home, settings or notification routes through `ProjectionApplication`.
The process suppresses automatic starts until a new explicit connection or USB attach. It cancels
pending reconnects and lets an in-flight controller maintenance operation finish rather than
interrupting a firmware write. Runtime permission prompts are scoped to an explicit discovery or
connection action. Optional microphone and notification controls are requested separately from
Settings, not as prerequisites for opening the home screen.

### Channel ownership and close order

Each long-lived channel has exactly one owner. A protocol may open several channels, but it
cannot transfer ownership to the host or to another protocol.

| Channel / resource | Owner | Opened by | Closed by | Failure rule |
| --- | --- | --- | --- | --- |
| Application session lease | `ProjectionApplication` | validated start | confirmed stop | A new owner waits for the old lease; acquired resources release in reverse order |
| Retained head-unit network | `RetainedHeadUnitNetworkOwner` | protocol network preparation | protocol release or retention expiry | A competing protocol crosses the same release barrier before opening transport |
| CarPlay AirPlay listeners | CarPlay VPN service | selected interface addresses | disconnect or session failure | All selected listeners must bind; partial failure closes every listener |
| CarPlay NCM/TUN | CarPlay VPN service | USB NCM ready | session close | TUN and NCM close together; no listener survives the attachment |
| CarPlay iAP2 link | CarPlay controller | USB link ready | session close | AirPlay teardown precedes link close |
| CarLife transport | CarLife session | USB or Wi-Fi established | session close | Socket close and network-restore outcome are reported separately |
| Audio and microphone | protocol session with `media-runtime` | stream SETUP | session close | Renderers and uplinks stop before transport close |
| Presentation | `HostProtocolPresentationMountController` | UI attach | detach or remount | A retired presentation cannot replace or clear another presentation's monitor |

Close order is the same for user disconnect, protocol failure and process shutdown:

1. Stop vehicle input and send the protocol teardown message while the transport is still usable.
2. Stop audio renderers, microphone uplinks and media diagnostics for the ending session.
3. Close protocol listeners and data channels.
4. Release the retained network lease.
5. Release the session lease; only then may a new start acquire it.

A channel that is already closed is not reopened by a late callback from the same generation.

## Configuration

The app writes one private, atomic `settings.json` containing `schemaVersion`, `product`, and
`protocols`. The product and each protocol supply field definitions to `SettingsDocumentCodec`;
all sections use the same `SettingsSchema` validation and JSON Schema 2020-12 generation. A typed
`SettingsDocument` is the unit of persistence, so a save never updates product and protocol files
separately. Explicit IDs still scope connection methods and protocol values.

On first run the app uses defaults; it does not import pre-release preference namespaces or
calibration files. Loading a settings JSON document preserves fields whose names, types and
constraints match the current schema. Incompatible fields fall back individually, and unknown
protocol/method IDs repair only their own preferences. An invalid document is preserved before a
repair. Device discoveries, pairings, detected display maxima and artwork
remain under their own owners. Live OEM navigation state is read by the settings entry point,
not by the document store.

A connection method stores only its network mode under `method_network.<protocol>.<method>.mode`.
`HEAD_UNIT_HOTSPOT` is the user's choice of the head unit hotspot, independent of how it is
provided. `HostNetworkPolicy` resolves this to a single `HeadUnitNetworkRequest` for either
protocol: `SYSTEM_HOTSPOT` uses the platform's live credentials; `MANUAL_HOTSPOT` uses the
shared `manual_hotspot.*` settings. Wi-Fi Direct and LocalOnlyHotspot do not consume the manual
configuration. The protocol adds only its own Wi-Fi Direct bootstrap data.

## Acceptance and extension status

Wireless CarPlay resolves live addresses only on the interface owned by its network lease. It
keeps the primary address plus one address of the other family; link-local IPv6 includes that
interface's scope. One attachment binds separate listeners to those specific IPv4/IPv6 addresses
on product port 7749. There is no wildcard listener, port search or implicit dual-stack assumption.
All selected listeners must bind before discovery starts; a partial failure closes every listener
and reports the failed address/port without publishing an endpoint that is not served.

Bonjour uses interface-bound mDNS for each served address, including API 21/22. Each discovery
callback selects the matching peer family and probes from that same local address/scope. iAP2
receives the same address list and port; the host scope suffix is not sent to the phone. Endpoint
credentials and public accessory identity remain under their existing owners. Disconnect closes
all listeners and mDNS instances. The wired NCM/TUN path still binds its one IPv6 address.

The pinned JmDNS jar is build-patched only at its multicast socket constructor to use
`SharedMdnsSocket.open`: create unbound, enable address reuse, then bind. API 21/22 otherwise
binds before reuse is enabled, preventing the second mDNS instance from sharing UDP 5353.
The patch validates the expected bytecode shape and fails if upstream construction changes;
it does not alter DNS parsing, announcements, ports or recovery. Interface mode never acquires
the competing Android NSD service. Build output stays under the module's build directory.

CarPlay has an opt-in `car_bluetooth_audio_enabled` protocol setting, shared by its wired and
wireless methods. It compiles to a display-only AirPlay declaration without audio formats,
latencies or audio feature bits. Local microphone capture, advanced audio mapping and packet
capture are disabled in the effective plan, without erasing their saved preferences. The OEM
navigation adapter is not prepared or written for this session. Siri and display input remain
available; media inputs are declined before the asynchronous vehicle router takes ownership,
and the Android now-playing session publishes metadata without playback controls. The original
car Bluetooth/AVRCP path owns playback. Wireless handoff closes only the projection bootstrap
and skips OEM HFP/A2DP profile release. This does not pair Bluetooth or force iOS audio routing;
the user must select the original Bluetooth audio source. Protocol settings stay locked during
a connection, and switching modes takes effect after saving while disconnected and reconnecting.

Electric-vehicle identification includes GB/T DC and AC `SupportedChargingConnectors` values
5 and 6. All currently supported electric vehicles use this China-market policy; there is no
connector enum, profile field or settings choice. Existing fresh-status availability rules
remain in place, and combustion/hybrid types are not advertised as electric vehicles.

The shipped protocols use one GeekPlay presentation and one projection Activity. A new protocol
supplies its descriptor, exact-method discovery/start policy, runtime session, presentation port
and typed settings fields. A new vehicle supplies profile data and, only when needed, an isolated
platform adapter. BYD and GKUI are gated by exact profiles and live capability evidence; unknown
vehicles keep public Android adapters. There is no additional UI extension axis.

Every change requires targeted tests plus
`./gradlew test lint assembleDebug verifyArchitectureBoundaries`. Device acceptance
covers API 22 and available head units, portrait/landscape, connection failures,
audio/navigation coexistence, input recovery and installed APK SHA-256 equality. Simulated catalog
tests demonstrate extension behavior, not support for untested real vehicles or future protocols.

The root `verifyArchitectureBoundaries` task inspects project dependencies during Gradle
configuration and fails on forbidden model/runtime/UI/protocol edges. It is configuration-cache
safe and is part of the full verification gate; architectural dependency direction is therefore
enforced rather than documented only.

## Upstream review policy

The October 2026 xcertplay and DiPlay trees are treated as reference implementations, not drop-in
source directories. Accepted generic protocol fixes include app-scoped wired VPN routing and
automatic initial CarPlay UI/map appearance. The existing bounded Bluetooth-iAP2 handoff fallback
and vehicle-status path already cover related upstream work.

Web displays, Compose UI replacement, HUD/cluster output and DiPlay's local-ADB vehicle-control
stack are intentionally excluded. BYD support starts with the narrow Tang centre-screen profile
above; private vehicle signals will be added only behind exact model and live-capability gates.
