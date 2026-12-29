package br.com.speedyofficer.datalab.scenario;

final class ScenarioErrors {

    private ScenarioErrors() {
    }

    static IllegalArgumentException erroDeValidacao(String mensagem) {
        return new IllegalArgumentException(mensagem + ". Cenario nao carregado.");
    }
}
