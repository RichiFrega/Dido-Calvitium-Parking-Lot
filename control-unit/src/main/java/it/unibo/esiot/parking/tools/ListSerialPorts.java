package it.unibo.esiot.parking.tools;

import jssc.SerialPortList;

/**
 * Utility program: prints the available serial ports (using JSSC), to find
 * out which one to write in config.json (serial.port), for example COM5.
 *
 * Run it with:
 * mvn compile exec:java "-Dexec.mainClass=it.unibo.esiot.parking.tools.ListSerialPorts"
 */
public final class ListSerialPorts {

    private ListSerialPorts() {
    }

    public static void main(final String[] args) {
        final String[] ports = SerialPortList.getPortNames();
        if (ports.length == 0) {
            System.out.println("No serial port found: is the Arduino connected?");
        }
        for (final String port : ports) {
            System.out.println(port);
        }
    }
}
