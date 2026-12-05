ifneq ($(KERNELRELEASE),)
obj-m := sm9s5422_interrupt.o
ccflags-y += -I$(src)/../include
else
ARCH := arm
BUILD_ROOT ?= $(HOME)/.cache/sm9s5422
KDIR ?= $(BUILD_ROOT)/linux
CROSS_COMPILE ?= $(BUILD_ROOT)/arm-eabi-4.6/bin/arm-eabi-
export ARCH CROSS_COMPILE
.PHONY: all clean
all:
	$(MAKE) -C "$(KDIR)" M="$(CURDIR)" modules
clean:
	$(MAKE) -C "$(KDIR)" M="$(CURDIR)" clean
endif
