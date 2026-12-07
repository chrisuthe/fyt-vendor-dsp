package main

import (
	"fmt"
	"os"
	"syscall"
	"unsafe"
)

const (
	I2C_SLAVE_FORCE = 0x0706
	I2C_RDWR        = 0x0707
	I2C_M_RD        = 0x0001
)

type i2cMsg struct {
	addr  uint16
	flags uint16
	len   uint16
	pad   uint16
	buf   uintptr
}

type i2cRdwrIoctlData struct {
	msgs  uintptr
	nmsgs uint32
	pad   uint32
}

func i2cReadRdwr(fd int, addr uint16, cmd []byte, readLen int) ([]byte, error) {
	rx := make([]byte, readLen)
	msgs := [2]i2cMsg{
		{addr: addr, flags: 0, len: uint16(len(cmd)), buf: uintptr(unsafe.Pointer(&cmd[0]))},
		{addr: addr, flags: I2C_M_RD, len: uint16(len(rx)), buf: uintptr(unsafe.Pointer(&rx[0]))},
	}
	data := i2cRdwrIoctlData{
		msgs:  uintptr(unsafe.Pointer(&msgs[0])),
		nmsgs: 2,
	}
	_, _, errno := syscall.Syscall(syscall.SYS_IOCTL, uintptr(fd), I2C_RDWR, uintptr(unsafe.Pointer(&data)))
	if errno != 0 {
		return nil, errno
	}
	return rx, nil
}

func main() {
	f, err := os.OpenFile("/dev/i2c-4", os.O_RDWR, 0)
	if err != nil {
		fmt.Printf("open /dev/i2c-4 err: %v\n", err)
		os.Exit(1)
	}
	defer f.Close()
	fd := int(f.Fd())

	// Read AK7738 Device ID: [0x40, 0x01, 0x00] -> 1 byte
	id, err := i2cReadRdwr(fd, 0x1c, []byte{0x40, 0x01, 0x00}, 1)
	if err != nil {
		fmt.Printf("I2C_RDWR DeviceID err: %v\n", err)
	} else {
		fmt.Printf("AK7738 DeviceID (0x40 0x01 0x00): 0x%02x\n", id[0])
	}

	// Read DSP1 CRAM Band 0 (addr 65 = 0x0041, 5x24-bit words = 15 bytes)
	cram, err := i2cReadRdwr(fd, 0x1c, []byte{0x49, 0x00, 0x41}, 15)
	if err != nil {
		fmt.Printf("I2C_RDWR DSP1 CRAM[65] err: %v\n", err)
	} else {
		fmt.Printf("DSP1 CRAM[65] (Band 0): ")
		for i := 0; i < 15; i += 3 {
			w := (uint32(cram[i]) << 16) | (uint32(cram[i+1]) << 8) | uint32(cram[i+2])
			fmt.Printf("0x%06x ", w)
		}
		fmt.Println()
	}
}
