LIBUSB_PREFIX := $(shell brew --prefix libusb)
CFLAGS := -O2 -Wall -Wextra -I$(LIBUSB_PREFIX)/include/libusb-1.0
LDFLAGS := -L$(LIBUSB_PREFIX)/lib -lusb-1.0 -lpthread

carlife-usb-bridge: carlife-usb-bridge.c
	$(CC) $(CFLAGS) -o $@ $< $(LDFLAGS)

.PHONY: clean
clean:
	rm -f carlife-usb-bridge
