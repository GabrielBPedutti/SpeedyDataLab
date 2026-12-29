package br.com.speedyofficer.datalab.identity;

/** Dá aos testes acesso ao cálculo interno do dígito verificador do chassi. */
public final class VinChecks {

    private VinChecks() {
    }

    public static char checkDigit(String vin) {
        return VehicleIdentifiers.calcularDigitoVerificador(vin);
    }
}
