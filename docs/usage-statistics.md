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

Reports contain a random installation UUID, usage date, attempted protocols, app build number,
Android API level, physical screen size and density, and the Android manufacturer, brand, model,
device and product labels. The known GeekPlay profile ID is included when available. These labels
describe the head-unit build, not necessarily the vehicle's retail model. GeekPlay generates the
UUID randomly, without reading a hardware ID. It stays the same across reboots and upgrades, is
excluded from backup, and resets with app data. The server uses it to count new installations and
avoid counting the same installation twice on a given day. It can link reports from the same
installation across days, so this is not fully anonymous reporting. No account is required.

Reports do not include hardware identifiers, a VIN, user-assigned device names, firmware
fingerprints, connection results, Wi-Fi credentials, GPS or vehicle location, logs, audio, or video.
Cloudflare supplies the source IP and its approximate country or territory when it handles an
upload. Each installation's daily usage record stores those values and the UTC time of the last
successful upload that included that usage date. A later upload for the same date replaces that
record's source details. These details describe the uploading network, not the car's location on
that usage date. Existing dates are not backfilled from the earlier installation-level snapshot.
The Worker does not log request bodies.

GeekPlay keeps its most recent seven **active dates**, not seven calendar days. It can upload on
the first day, with at most one acknowledged batch per upload day. Later activity on a previously
reported day is merged on a later opportunity. Opening GeekPlay or a change to its default network
can trigger an attempt; there are no timers, reachability probes or network changes. On older
Android, Internet recovery without a system connectivity notification may not be noticed until
GeekPlay returns to the foreground.
