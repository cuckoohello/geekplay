# gocsdk CarPlay UUID128 Patch Manifest

> [!CAUTION]
> This manifest preserves the failed `73363b33…13f4` binary. Isolated execution on E01 reproduces
> SIGBUS/BUS_ADRALN at its unaligned STM instruction `0x4968A`, before the constructor returns.
> Its primitive `0x16` is also wrong: the target's idle/activated dispatch entries are null,
> whereas `0x0F` selects the UUID128 handlers. Keep this file as evidence.
> The [v2 validation record](GOCSDK-UUID128-V2-VALIDATION.md) supersedes the earlier diagnosis,
> including the incorrect advice to reverse UUID bytes.

## Identity

- Repository: `/Users/bytedance/Projects/WirelessDiPlay`
- Branch and HEAD at import: `feat/e01-wireless-prep` /
  `b8b6f8d686989a2c8cf239ddd1d1d45da34141b1`
- Generation workspace: `/Users/bytedance/Projects/xcertplay/upgrade_unpack/GE13`
- Generation workspace HEAD: `8154ac6c494a831edc3e20f7e3438188bffe1104`
- Note: the imported binaries are untracked, so their identities are enforced by SHA-256 rather
  than Git.
- Source: `gocsdk-original`
- Source SHA-256: `10e594dff333a9b49b939439db6ac7992c23d1df1a4486894b63967dd003f952`
- Patched copy: `gocsdk-spp`
- Patched SHA-256: `73363b33c6c4090144d80dec85d51df466d9f62175409ec82acdfe052ff113f4`
- File size: `2841668` bytes, unchanged
- ELF BuildID: `b69666a0d3a4f7f11536063ca651108defdf3910`, unchanged

## Change Matrix

| Offset | Before | After | Reason | Impact |
| --- | --- | --- | --- | --- |
| `0x49650..0x496A7` | Standard SPP request builder: allocates `0x1C`, primitive `0x0000` | **Invalid tested patch:** allocates `0x2C`, primitive `0x0016`, embeds the CarPlay UUID and security level `1` | Intended to route `goc_spp` through UUID128 SDP search | Unaligned STM faults before return; additionally `0x16` has no idle/activated handler |
| `0x496A8..0x496AB` | Original final instruction bytes | Unchanged | Preserve the next function boundary | No code or data after the replacement payload is overwritten |
| `0xBDB54..0xBDB55` | `00 20` (`movs r0, #0`) | `01 20` (`movs r0, #1`) | Enable SPP task and socket path | `/dev/socket/goc_spp` and its associated SPP processing path are enabled |

Only 71 bytes differ between the source and patched files. Every differing byte is inside the two approved ranges.

## Constructed Primitive

| Structure offset | Size | Value |
| --- | ---: | --- |
| `+0x00` | 2 | **invalid:** primitive `0x0016`; UUID128 connect requires `0x000F` in the matching API |
| `+0x02` | 2 | caller-provided app handle |
| `+0x04` | 8 | caller-provided Bluetooth address |
| `+0x0C` | 1 | role `2` |
| `+0x0D` | 1 | `validPortPar = 0` |
| `+0x0E` | 1 | `requestPortPar = 0` |
| `+0x0F` | 1 | padding `0` |
| `+0x10` | 10 | initialized by `CsrBtPortParDefault` at `0x6D8FC` |
| `+0x1A` | 16 | `00000000-deca-fade-deca-deafdecacafe` |
| `+0x2A` | 2 | security level `1` |

The builder calls `CsrPmemAlloc` at `0x19428`. Both calls were linked at VMA `0x49650` and verified
from the patched ELF disassembly. The structure layout alone did not validate its primitive ID.

## Static Acceptance

- [x] Source SHA-256 matches the approved input.
- [x] Patched file size matches the source.
- [x] Patched file remains an ARM32 little-endian PIE ELF.
- [x] Replacement payload is `0x58` bytes and fits inside the `0x5C`-byte function region.
- [x] UUID literal starts at `0x49698` and is 4-byte aligned.
- [x] `0x496A8` and the next function at `0x496AC` are unchanged.
- [x] Caller at `0x468B2` still calls `0x49650`.
- [x] Caller still sends the returned message with event class `0x010B`.
- [x] Gate at `0xBDB54` disassembles as `movs r0, #1`.
- [x] Full-file diff contains no changes outside the approved ranges.
- [ ] Primitive matches `CSR_BT_SPP_EXTENDED_UUID_CONNECT_REQ` (`0x000F`). The tested binary fails
  this check.
- [x] Canonical UUID order is correct for this target's SPP/SDP path: exact ELF code copies bytes
  unchanged after `35 11 1C`. Do not apply the flexible/GATT UUID type's little-endian convention.
- [ ] Copy alignment: old `STM` to buffer `+0x1A` fails; v2 uses native byte-copy helper.

## Deployment Preconditions

1. Verify the target vehicle file SHA-256 is exactly the source hash above. Do not deploy this patch to another firmware build.
2. Back up the target `system/bin/gocsdk`, including its ownership, mode, SELinux label, and filesystem metadata.
3. Replace only `system/bin/gocsdk` through the already validated GE13 image-repack or writable-system procedure.
4. Preserve the original file metadata. Restart `gocsdk` through its verified service owner or reboot the unit; do not guess an init service name.
5. Verify the deployed file SHA-256 equals the patched hash before starting the Bluetooth test.

These deployment steps are superseded for SHA
`73363b33c6c4090144d80dec85d51df466d9f62175409ec82acdfe052ff113f4`.
Do not deploy or issue another connection request with that file.

## Rollback

Restore `gocsdk-original`, whose SHA-256 is
`10e594dff333a9b49b939439db6ac7992c23d1df1a4486894b63967dd003f952`,
preserve the target metadata, and restart the same service or reboot.

## Runtime Acceptance

- [ ] `gocsdk` starts without crash or restart loop.
- [ ] `/dev/socket/goc_spp` is present and accepts the existing raw 12-hex-digit MAC command.
- [ ] SDP traffic contains `35 11 1C 00 00 00 00 DE CA FA DE DE CA DE AF DE CA CA FE`.
- [ ] The UUID128 search returns the iPhone RFCOMM server channel.
- [ ] RFCOMM connects and the existing `goc_spp` data path remains usable.
- [ ] Disconnect and reconnect both complete without a stale SPP state.
- [ ] The wireless CarPlay flow advances beyond Bluetooth service discovery.

Static verification does not replace these vehicle-side checks.

## Runtime Result — 2026-09-29

- The file started from `/data/local/tmp`, created `goc_spp`, activated two SPP instances, and
  preserved HFP/A2DP before the connection attempt.
- A single bounded attempt completed the 12-byte address and six-byte iAP2 marker writes.
- The first read then failed with `ECONNRESET`.
- Native PID `31127` logged `spp-connect-request-issued`, exited, and was replaced by PID `1783`,
  which recreated the socket and reactivated both instances.
- No `SPP_CONNECT_IND`, RFCOMM success, iAP2 readiness, or `0xAA00` was observed.
- Target dispatcher VMA `0x2B0B34` maps `0x0F` to `0x47C89`/`0x48A71`; `0x16` is
  null in idle/activated states. No evidence proves the failed attempt entered an audio handler.
- Target SDP routine `0x68F34..0x68F66` copies UUID bytes unchanged. The earlier LSB-first
  claim based on a flexible/GATT UUID comment was incorrect for this path.
- Subsequent isolated ARM32 execution of the old builder reproduced SIGBUS/code 1 at `0x4968A`
  in all three cases. Candidate v2 passed fields, canaries and native SDP output in all three.

Full evidence: `../artifacts/wireless-carplay/uuid128-run-20260929/summary.md`.
