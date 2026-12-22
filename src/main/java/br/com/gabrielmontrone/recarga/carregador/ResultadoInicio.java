package br.com.gabrielmontrone.recarga.carregador;

public enum ResultadoInicio {
    // Com certeza ligado para esta recarga.
    LIGADO,
    // Com certeza não ligou para esta recarga, e tentar de novo não adianta.
    COM_DEFEITO, OCUPADO,
    // Com certeza não ligou, mas pode ligar daqui a pouco.
    INDISPONIVEL,
    // Pode ter ligado ou não: só perguntando ao conector.
    SEM_CERTEZA
}
