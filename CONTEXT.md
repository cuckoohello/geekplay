# GeekPlay domain vocabulary

| Term | Meaning in this project |
| --- | --- |
| Head unit | Android host that owns the screen, audio and input resources used by an active projection session. |
| Connection method | A protocol-scoped way to start a session, such as USB attachment, selecting a device, or waiting for a phone. A discovery offer names the method, its current availability and its eligible targets. |
| Session lease | Exclusive ownership of projection resources. A window can detach or reattach while the session still holds the lease. |
| Head-unit profile | Immutable facts about a manufacturer, platform, model and firmware, including declared capabilities, calibration and first-install defaults. |
| Runtime evidence | Facts observed at the capability boundary, such as a live service or the result of reading a mixer setting. |
| Resolved head unit | A matched profile combined with runtime evidence for the capabilities that require it. Unknown hardware uses the standard Android profile. |
| Composition root | The application code that selects registered implementations and supplies network, audio and vehicle ports to a session. |
| Vehicle semantics | Typed input or output such as a voice key, turn guidance or fresh vehicle status. Platform adapters translate the vehicle-specific representation. |

For ownership and data flow, see the [architecture guide](docs/architecture.md). For observable behavior and acceptance criteria, use the [product specifications](specs/README.md).
