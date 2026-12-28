package br.com.speedyofficer.datalab.identity;

/** Test access to the VIN check digit without widening the production API. */
public final class VinChecks {

    private VinChecks() {
    }

    public static char checkDigit(String vin) {
        return VehicleIdentifiers.checkDigit(vin);
    }
}
