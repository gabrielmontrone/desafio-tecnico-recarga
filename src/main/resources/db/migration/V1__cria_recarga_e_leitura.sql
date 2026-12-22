CREATE TABLE recarga (
    id               UUID          NOT NULL,
    tenant_id        VARCHAR(20)   NOT NULL,
    conector_id      VARCHAR(20)   NOT NULL,
    conector_ativo   VARCHAR(20)   NULL,
    status           VARCHAR(20)   NOT NULL,
    etapa_pendente   VARCHAR(20)   NULL,
    motivo           VARCHAR(255)  NULL,
    tarifa           DECIMAL(8,4)  NOT NULL,
    energia_wh       BIGINT        NULL,
    valor            DECIMAL(10,2) NULL,
    etapa_desde      DATETIME(3)   NOT NULL,
    tentativas       INT           NOT NULL DEFAULT 0,
    proxima_acao_em  DATETIME(3)   NULL,
    recibo_chave     VARCHAR(100)  NULL,
    criada_em        DATETIME(3)   NOT NULL,

    CONSTRAINT pk_recarga PRIMARY KEY (id),

    -- Regra 1: só uma recarga ativa por conector (NULLs não se chocam)
    CONSTRAINT uk_recarga_conector_ativo UNIQUE (conector_ativo),

    CONSTRAINT ck_recarga_status CHECK (status IN 
        ('INICIANDO', 'CARREGANDO', 'ENCERRANDO', 'CONCLUIDA', 'FALHOU', 
        'PENDENTE')),

    CONSTRAINT ck_recarga_etapa_pendente CHECK (
        (status = 'PENDENTE' AND etapa_pendente IS NOT NULL
            AND etapa_pendente IN ('INICIANDO', 'ENCERRANDO', 'LEITURA_FINAL'))
        OR (status <> 'PENDENTE' AND etapa_pendente IS NULL)),

    -- A trava acompanha o status: NULL se e só se a recarga é final
    CONSTRAINT ck_recarga_trava CHECK (
        (status IN ('CONCLUIDA', 'FALHOU')) = (conector_ativo IS NULL)),

    CONSTRAINT ck_recarga_trava_conector CHECK (
        conector_ativo IS NULL OR conector_ativo = conector_id)
);

-- A varredura procura as recargas com o próximo passo vencido
CREATE INDEX ix_recarga_proxima_acao ON recarga (proxima_acao_em);

CREATE TABLE leitura (
    leitura_id   UUID        NOT NULL,
    recarga_id   UUID        NOT NULL,
    sequencia    INT         NOT NULL,
    medidor_wh   BIGINT      NOT NULL,
    ultima       BOOLEAN     NOT NULL,
    medido_em    DATETIME(3) NOT NULL,
    recebida_em  DATETIME(3) NOT NULL,

    -- Regra 2: a repetida tem o mesmo leitura_id e é recusada aqui
    CONSTRAINT pk_leitura PRIMARY KEY (leitura_id),
    CONSTRAINT fk_leitura_recarga FOREIGN KEY (recarga_id) REFERENCES recarga (id)
);

-- Não é único de propósito: a pergunta 3 pode pedir para gravar leituras em conflito
CREATE INDEX ix_leitura_recarga_sequencia ON leitura (recarga_id, sequencia);