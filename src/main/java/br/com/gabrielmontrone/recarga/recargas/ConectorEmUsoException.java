package br.com.gabrielmontrone.recarga.recargas;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.CONFLICT)
class ConectorEmUsoException extends RuntimeException {
    ConectorEmUsoException(String conectorId) {
        super("O conector " + conectorId + " já está em uso");
    }
}