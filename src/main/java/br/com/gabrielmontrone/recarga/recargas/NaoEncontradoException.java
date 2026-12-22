package br.com.gabrielmontrone.recarga.recargas;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.NOT_FOUND)
class NaoEncontradoException extends RuntimeException {
    NaoEncontradoException(String mensagem) {
        super(mensagem);
    }
}