package br.com.speedyofficer.datalab.scenario;

final class ScenarioErrors {

    private ScenarioErrors() {
    }

    static IllegalArgumentException error(String message) {
        return new IllegalArgumentException(message + ". Cenario nao carregado.");
    }
}
