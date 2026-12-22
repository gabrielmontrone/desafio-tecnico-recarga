package br.com.gabrielmontrone.recarga.recargas;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.CONFLICT)
class RecargaNaoIniciadaException extends RuntimeException {
    RecargaNaoIniciadaException() {
        super("A recarga ainda não começou. Tente encerrar de novo em instantes.");
    }
}
