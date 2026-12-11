# Usage statistics

Usage statistics help prioritize support for head units and projection protocols. They are separate
from diagnostic reports shared manually by the user.

Builds configured with a statistics endpoint report daily GeekPlay usage by default. To disable it,
open **Settings > System > About > Acknowledgements and licenses**, select **View**, and turn off
**Share usage statistics**. Disabling stops new uploads and clears pending
reports. It does not change projection or remove already received reports. Re-enabling keeps the
same installation ID. Builds without an endpoint do not collect or send statistics.

A day is active when GeekPlay is opened or a projection connection is attempted, even if it fails.
CarPlay and CarLife are counted independently; switching tabs does not count as an attempt. An
installation counts at most once per day, not once per protocol. A new installation is counted on
its earliest reported usage day. Days use UTC+08:00 and are attributed to usage, not upload time.
These are counts of reporting installations, not people, downloads, or all offline head units.

Reports contain a random installation UUID, usage date, attempted protocols, per-protocol and
wired/wireless attempt/success/failure/canceled counts, the attempt trigger (user, USB attach,
auto-start or retry), the selected Wi-Fi mode, stable failure codes, app build number, Android API level, physical
screen size and density, and the Android manufacturer, brand, model, device and product labels. The
known GeekPlay profile ID is included when available. These labels describe the head-unit build, not
necessarily the vehicle's retail model. GeekPlay generates the UUID randomly, without reading a
hardware ID. It stays the same across reboots and upgrades, is excluded from backup, and resets with
app data. The server uses it to count new installations and avoid counting the same installation
twice on a given day. It can link reports from the same installation across days, so this is not
fully anonymous reporting. No account is required.

A failure code is stable and namespaced by protocol, for example
`carlife.network.cl-113` or `carplay.protocol.iap2-ready`. It identifies the failure class, not a
specific vehicle, phone, log line or free-form message. The report contains failure counts and
codes, but no failure detail text. New clients send `schemaVersion: 3`; the server still accepts
older `schemaVersion: 1` and `2` reports. Schema v3 records the attempt trigger and Wi-Fi mode.
It also records `canceled` when the user disconnects before the attempt reaches success or failure;
older v3 clients omit the field and the server treats it as zero. `attempts` remains the total, so
`attempts - successes - failures - canceled` is the number of attempts still waiting for a terminal
state (normally zero; a non-zero value means the process ended before recording one).
Wireless failures additionally record the actual network backend only when it differs from the
selected mode's normal implementation, such as a local-only hotspot falling back to Wi-Fi Direct
or a head-unit hotspot using an OEM private SoftAP.

Reports do not include hardware identifiers, a VIN, user-assigned device names, firmware
fingerprints, per-attempt failure detail, Wi-Fi credentials, GPS or vehicle location, logs, audio, or video.
Cloudflare supplies the source IP and its approximate country or territory when it handles an
upload. Each installation's daily usage record stores those values and the UTC time of the last
successful upload that included that usage date. A later upload for the same date replaces that
record's source details. These details describe the uploading network, not the car's location on
that usage date. Existing dates are not backfilled from the earlier installation-level snapshot.
The Worker does not log request bodies.

GeekPlay keeps its most recent seven **active dates**, not seven calendar days. A changed pending
snapshot is uploaded on the next opportunity, so an attempt and its later success or failure can
produce more than one upload on the same day. Re-uploading the same unchanged snapshot is skipped.
Opening GeekPlay, a connection state change, or a change to its default network can trigger an
attempt; there are no timers, reachability probes or network changes. On older Android, Internet
recovery without a system connectivity notification may not be noticed until GeekPlay returns to
the foreground. While the head unit is running its own hotspot for projection, that interface may
have no upstream Internet; the success/failure update stays in the local journal and is uploaded
after the head unit regains a network route.
