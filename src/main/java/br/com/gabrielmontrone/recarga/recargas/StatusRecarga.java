package br.com.gabrielmontrone.recarga.recargas;

public enum StatusRecarga {
    INICIANDO, CARREGANDO, ENCERRANDO, CONCLUIDA, FALHOU, PENDENTE;

    boolean ehFinal() {
        return this == CONCLUIDA || this == FALHOU;
    }
}