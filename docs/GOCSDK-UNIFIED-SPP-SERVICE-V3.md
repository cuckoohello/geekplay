# GOCSDK unified SPP service v3

## Scope

- Baseline branch/commit: `feat/e01-wireless-on-7b3667c` /
  `8787e1f0017ff6ab5277d5f1c6709f98d11fff26`
- Stock ELF SHA-256:
  `10e594dff333a9b49b939439db6ac7992c23d1df1a4486894b63967dd003f952`
- Local candidate:
  `artifacts/wireless-carplay/unified-spp-service-validation/gocsdk-spp-unified-v3`
- Candidate SHA-256:
  `ae95232d38356f335d86250b77a4f7728f4d73164ec3565226cf1b3a3e2a1bd9`
- APK asset and firmware manager payload use the same v3 SHA shown above.
- The candidate has not been installed or started on E01.
- No TCC, Viking, Monad, or other remote configuration changes are involved.

This candidate only selects the RFCOMM service and exposes the existing raw
duplex stream. It does not add status frames, protocol negotiation, fallback,
or a new lifecycle state machine.

## Unified handshake

Every client writes exactly 13 bytes before any RFCOMM payload:

```text
+0x00  service     1 byte
+0x01  BD_ADDR     12 uppercase ASCII hexadecimal bytes
```

Service values:

| Value | Service | Native request |
| ---: | --- | --- |
| `1` | iAP2 | primitive `0x000F`, UUID `00000000-deca-fade-deca-deafdecacafe` |
| `2` | Serial Port | stock primitive `0x0000`, UUID16 `0x1101` |

The old 12-byte address-only handshake is intentionally unsupported. APK and
gocsdk must be upgraded and rolled back together.

## Responsibilities

### gocsdk

1. Accumulate the 13-byte handshake using the existing per-client buffer.
2. Parse bytes `1..12` with the unchanged stock Bluetooth address parser.
3. Carry the service byte through the existing request call and clear it before
   later address copies or comparisons.
4. Select the iAP2 UUID128 or stock SPP request builder.
5. Forward raw RFCOMM bytes in both directions.

### GeekPlay

1. Select `GocRfcommService.IAP2` for wireless CarPlay.
2. Select `GocRfcommService.SERIAL_PORT` for CarLife bootstrap.
3. Keep CarPlay and CarLife sessions mutually exclusive.
4. Own iAP2/MFi/AirPlay or CarLife bootstrap/Wi-Fi Direct/Type 9 above the raw
   byte stream.

## Change matrix

| Location | Before | After | Reason | Impact |
| --- | --- | --- | --- | --- |
| `0x3559E..0x355A1` | Read up to 12 bytes | Read up to 13 bytes | Add explicit service prefix | Existing stream accumulation retained |
| `0x355B0..0x355B1` | Complete at 12 bytes | Complete at 13 bytes | Match new handshake | No payload byte is consumed |
| `0x355C8..0x35609` | Parse 12-byte MAC and log parse failure | Parse `buffer+1`, carry service, stock SPP helper in reclaimed failure-log space | Keep patch local to `goc_spp` reader | Shared MAC parser is unchanged |
| `0x468A0..0x468B7` | Build fixed request | Consume service, clear padding, call selector builder | Pass one explicit choice | Later address semantics unchanged |
| `0x468D4..0x468D7` | Log role from `r9` | Log constant role `2` | Caller no longer uses `r9` | Log value unchanged |
| `0x49650..0x496A7` | Stock standard SPP builder | Service `1` iAP2, service `2` stock SPP | Support both projections | Next function remains unchanged |
| `0xBDB54` | SPP feature disabled | Enabled | Create task and `goc_spp` | Same gate as v2 |

The generated ELF differs from stock in 165 bytes, only within the listed
ranges. File size and Build ID remain unchanged.

## Build

```bash
python3 scripts/e01-build-dual-spp-candidate.py \
  --stock /absolute/path/to/gocsdk-original
```

The generator verifies the exact stock SHA, changed-byte whitelist, payload
sizes, and adjacent function boundaries. It never uploads or starts the result.

## Validation

- Exact ELF:
  - reader immediate payload: 6 bytes;
  - reader tail plus stock helper: 66 bytes, exactly the reclaimed region;
  - caller payload: 24 bytes;
  - log payload: 4 bytes;
  - service builder payload: 80 bytes inside the 88-byte region.
- ARM32 isolated probe on HONOR NTH-AN00:
  `handshake=pass iap2=pass spp=pass`.
- The probe verified:
  - stock address parsing from handshake bytes `1..12`;
  - exact 44-byte iAP2 request and SDP serialization;
  - exact 28-byte stock SPP request;
  - bounded allocations and intact canaries.
- Gradle: `545` debug unit tests passed with zero failures/errors.
- Release lint passed for `shared`, `common`, and `mobile`.
- APK v3 payload SHA gate passed.

## Rollback

No vehicle rollback is needed because v3 has not been deployed.

For a future temporary E01 test:

1. Record the current `/system/bin/gocsdk` SHA and process tree.
2. Preserve the currently installed v2 ELF before any permanent install.
3. Run v3 only from `/data/local/tmp`; do not overwrite `/system`.
4. On failure, stop the temporary process and restart the existing system
   daemon. Its SHA must return to the value recorded in step 1.
5. Verify listener ownership, HFP/A2DP/PBAP, pairing, auto-reconnect, and
   wireless CarPlay return to baseline.

## Connected acceptance

- [ ] Service `1` completes native iAP2 RFCOMM and AA00.
- [ ] Service `2` connects to CarLife head-unit 4.0 compatible UUID `0x1101`.
- [ ] The 13-byte handshake works when split across multiple LocalSocket reads.
- [ ] The first RFCOMM payload byte is preserved.
- [ ] CarPlay and CarLife each pass five disconnect/reconnect cycles.
- [ ] HFP/A2DP/PBAP, pairing database, calls, and media have no regression.
