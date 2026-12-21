# Rede de recarga

> Em construção. As seções marcadas com *(desenho)* descrevem o que foi decidido
> e ainda não está implementado; o porquê de cada decisão está no [DECISOES.md](DECISOES.md).

## O que é

Serviço que liga carregadores de carros elétricos, acompanha a recarga pelas leituras
do medidor e cobra o valor registrado, com o recibo guardado no S3. Atende várias redes (tenants):
cada rede só vê e comanda as próprias recargas.

Java 21 e Spring Boot, com MariaDB, RabbitMQ e um emulador de S3 (S3Mock).

## Como rodar

```bash
docker compose up --build
```

| Serviço | Porta | Para quê |
| --- | --- | --- |
| app | 8080 | API do motorista e `POST /leituras` |
| simulador | 8099 | Os carregadores; `GET /token` e `GET /extrato` |
| mariadb | 3306 | Banco (`recarga` / `recarga`) |
| rabbitmq | 5672, 15672 | Fila; painel em http://localhost:15672 (`guest` / `guest`) |
| s3 | 9090 | S3Mock, com o bucket `recibos` |

O simulador e a app assinam e validam o JWT com o mesmo `JWT_SECRET`
(padrão de desenvolvimento no `docker-compose.yml`; só para teste).

### Pedir uma recarga *(desenho)*

```bash 
TOKEN=$(curl -s "http://localhost:8099/token?tenant=acme")

curl -X POST http://localhost:8080/recargas \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"conectorId": "ACME-01"}'
```

Para conferir o que os carregadores registraram de verdade: `curl http://localhost:8099/extrato`.

## Componentes *(desenho)*

![Componentes: motorista e simulador fora do serviço; API, /leituras, varredura e consumidor na aplicação; MariaDB, RabbitMQ e S3Mock na infraestrutura](docs/componentes.svg)

| Peça | Papel |
| --- | --- |
| API do motorista | Valida o JWT, grava a recarga e publica o id depois do commit |
| `POST /leituras` | Grava cada leitura e responde 2xx; ao receber a última, publica "concluir" |
| RabbitMQ | Leva só o id da recarga até o consumidor |
| Consumidor | Faz o próximo passo da recarga: ligar, desligar, calcular o valor, subir o recibo |
| Varredura | A cada 1 s, publica de novo as recargas cujo próximo passo venceu |
| MariaDB | Fonte da verdade: o status e a hora do próximo passo de cada recarga |

Três regras do desenho:

- O banco é a verdade; a mensagem é só um aviso. Mensagem perdida, a varredura cobre; repetida, o consumidor vê que o passo já foi feito.
- Só o consumidor fala com os carregadores e com o S3, e só depois de a recarga existir no banco.
- Só o consumidor leva uma recarga a um estado final.

## Ciclo da recarga *(desenho)*

![Ciclo: INICIANDO, CARREGANDO, ENCERRANDO e CONCLUIDA no caminho feliz; FALHOU só com certeza; na dúvida, PENDENTE, resolvida pela reconciliação](docs/ciclo.svg)

| De | Para | Quando | Quem faz |
|---|---|---|---|
| (nada) | INICIANDO | `POST /recargas`, se o conector não tem recarga ativa; senão, 409 | API |
| INICIANDO | CARREGANDO | 200 do `/iniciar` ou uma leitura da recarga, o que chegar primeiro | consumidor ou `/leituras` |
| INICIANDO | FALHOU | recusa clara (422), ou prazo de 60 s estourado e o GET confirma LIVRE | consumidor |
| INICIANDO | PENDENTE (INICIANDO) | prazo de 60 s estourado e o GET também não responde | consumidor |
| CARREGANDO | ENCERRANDO | `POST /recargas/{id}/encerrar` (202) | API |
| ENCERRANDO | CONCLUIDA | temos a leitura de `sequencia` 0 e a `ultima`; calcula o valor | consumidor |
| ENCERRANDO | PENDENTE (ENCERRANDO) | prazo do `/parar` estourado e nada confirma que desligou | consumidor |
| ENCERRANDO | PENDENTE (LEITURA_FINAL) | conector LIVRE, mas a `ultima` não chegou em ~3 min | consumidor |
| PENDENTE | CARREGANDO, FALHOU ou CONCLUIDA | a reconciliação pergunta de novo ao carregador | consumidor (acordado pela varredura) |

- **Ativa** = INICIANDO, CARREGANDO, ENCERRANDO e PENDENTE. Enquanto há uma ativa, um novo pedido para o mesmo conector leva 409.
- **FALHOU só com certeza** de que o conector está desligado. Na dúvida, PENDENTE.
- **PENDENTE (LEITURA_FINAL)** não se resolve sozinha: precisa de uma pessoa. Não inventamos valor.