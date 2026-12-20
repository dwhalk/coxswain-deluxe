package svenmeier.coxswain.rower.wired;

import org.junit.Test;

import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.rower.wired.usb.ITransfer;
import svenmeier.coxswain.rower.wired.usb.TestTransfer;

import static org.junit.Assert.assertEquals;

/**
 */
public class Protocol4Test {

	Measurement measurement = new Measurement();

	@Test
	public void test() throws Exception {
		TestTransfer transfer = new TestTransfer();
		TestTrace trace = new TestTrace();

		Protocol4 protocol = new Protocol4(transfer, trace);
		assertEquals(115200, transfer.baudrate);
		assertEquals(0, transfer.dataBits);
		assertEquals(TestTransfer.PARITY_NONE, transfer.parity);
		assertEquals(ITransfer.STOP_BIT_1_0, transfer.stopBits);
		assertEquals(false, transfer.tx);
		protocol.setThrottle(0);

		assertEquals(Protocol4.VERSION_UNKOWN, protocol.getVersion());

		protocol.transfer(measurement);
		transfer.assertOutput("USB\r\n");
		assertEquals(Protocol4.VERSION_UNKOWN, protocol.getVersion());

		transfer.setupInput("_WR_\r\n");
		protocol.transfer(measurement);
		transfer.assertOutput("IV?\r\n");
		assertEquals(Protocol4.VERSION_UNKOWN, protocol.getVersion());

		transfer.setupInput("IV42020\r\n");
		protocol.transfer(measurement);
		assertEquals("42020", protocol.getVersion());

		transfer.setupInput("IDT1E1151515\r\n");
		protocol.transfer(measurement);
		assertEquals(((15 * 60) + 15)*60 +15, measurement.getDuration());

		transfer.setupInput("IDT08A0003E8\r\n");
		protocol.transfer(measurement);
		assertEquals(1, measurement.getEnergy());

		// incomplete
		transfer.setupInput("IDT08A0003");
		protocol.transfer(measurement);

		assertEquals("#protocol 4>USB<_WR_#handshake complete>IV?<IV42020#version 42020>IRD140<IDT1E1151515>IRD057<IDT08A0003E8>IRD1A5>IRD14A", trace.toString());
	}

	@Test
	public void speedFollowsTheMonitorSplit() throws Exception {
		TestTransfer transfer = new TestTransfer();
		Protocol4 protocol = new Protocol4(transfer, new TestTrace());
		protocol.setThrottle(0);

		protocol.transfer(measurement);
		transfer.setupInput("_WR_\r\n");
		protocol.transfer(measurement);

		// averaged register only
		transfer.setupInput("IDD14A0122\r\n");
		protocol.transfer(measurement);
		assertEquals(290, measurement.getSpeed());

		// the display shows 2:05, high byte first
		transfer.setupInput("IDD1A57D00\r\n");
		protocol.transfer(measurement);
		assertEquals(400, measurement.getSpeed());

		// the register changes, the display still wins
		transfer.setupInput("IDD14A0100\r\n");
		protocol.transfer(measurement);
		assertEquals(400, measurement.getSpeed());

		// no split on the display
		transfer.setupInput("IDD1A50000\r\n");
		protocol.transfer(measurement);
		assertEquals(256, measurement.getSpeed());
	}
}
