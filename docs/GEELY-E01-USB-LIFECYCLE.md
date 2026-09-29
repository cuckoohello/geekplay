# Geely E01 USB lifecycle

## Behavior

The app distinguishes physical iPhone USB changes from a CarPlay protocol
failure:

| Event | Target screen | Session behavior |
| --- | --- | --- |
| Apple USB attach | CarPlayHost connection waiting screen | Existing `USB_DEVICE_ATTACHED` activity filter starts or foregrounds the host |
| Apple USB detach | GeekPlay Home | Stop the controller, VPN/NCM transport, foreground service, and retry loop |
| AirPlay/iAP2 transport error without a USB detach | CarPlayHost connection waiting screen | Keep the existing exponential reconnect behavior |

The attach filter accepts Apple vendor ID `0x05ac`; product IDs vary through
the iPhone's CarPlay USB re-enumeration.

## Runtime validation

1. Start from GeekPlay Home with no iPhone attached.
2. Insert an iPhone data cable and confirm the CarPlayHost waiting page opens.
3. Complete a CarPlay connection, then physically remove the USB cable.
4. Confirm GeekPlay Home opens without showing a reconnecting loop.
5. Reinsert the cable and confirm the waiting page opens again.
6. Simulate a non-USB transport interruption where practical and confirm the
   host stays on its connection waiting page and retries.

On a root E01 shell, collect:

```sh
logcat -v time | grep -iE 'iPhone USB detached|reconnecting|geekplay'
```

## Rollback

Revert the commit that adds `IphoneUsbDetachRouting` and the
`CarPlayHostActivity` detach receiver:

```sh
git revert <usb-lifecycle-commit>
```
