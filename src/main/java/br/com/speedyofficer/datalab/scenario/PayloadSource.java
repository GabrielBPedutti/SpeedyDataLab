package br.com.speedyofficer.datalab.scenario;

/** Metadados que associam um arquivo de origem a um passo da jornada. */
record PayloadSource(String name, String step, String movement, String direction) {
}
