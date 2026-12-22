# Rede de recarga

O porquê de cada decisão está no [DECISOES.md](DECISOES.md).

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

### Fazer uma recarga

```bash
TOKEN=$(curl -s "http://localhost:8099/token?tenant=acme")

curl -X POST http://localhost:8080/recargas \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"conectorId": "ACME-01"}'
```

Com o `id` da resposta:

```bash
ID=cole-o-id-aqui

curl http://localhost:8080/recargas/$ID -H "Authorization: Bearer $TOKEN"

curl -X POST http://localhost:8080/recargas/$ID/encerrar -H "Authorization: Bearer $TOKEN"
```

O `encerrar` responde 202 e o conector desliga em seguida. Enquanto a recarga ainda está ligando,
ele responde 409: desligar nessa hora poderia chegar ao carregador antes do pedido de ligar.

Para conferir o que os carregadores registraram de verdade: `curl http://localhost:8099/extrato`.
Os recibos ficam no S3, em `recibos/{rede}/{id da recarga}.json`.

### Testes

```bash
./mvnw verify
```

Precisa só de Java 21 e Docker: os testes sobem o próprio banco, a fila e o S3. O GitHub Actions roda o
mesmo comando a cada push.

## Componentes

![Componentes: motorista e simulador fora do serviço; API, /leituras, varredura e consumidor na aplicação; MariaDB, RabbitMQ e S3Mock na infraestrutura](docs/componentes.svg)

| Peça | Papel |
| --- | --- |
| API do motorista | Valida o JWT, grava a recarga e publica o id depois do commit |
| `POST /leituras` | Grava cada leitura e responde 2xx; a última deixa a recarga pronta para a varredura chamar o consumidor |
| RabbitMQ | Leva só o id da recarga até o consumidor |
| Consumidor | Faz o próximo passo da recarga: ligar, desligar, calcular o valor, subir o recibo |
| Varredura | A cada 1 s, publica de novo as recargas cujo próximo passo venceu |
| MariaDB | Fonte da verdade: o status e a hora do próximo passo de cada recarga |

Três regras:

- O banco é a verdade; a mensagem é só um aviso. Mensagem perdida, a varredura cobre; repetida, o consumidor vê que o passo já foi feito.
- Só o consumidor fala com os carregadores e com o S3, e só depois de a recarga existir no banco.
- Só o consumidor leva uma recarga a um estado final.

## Ciclo da recarga

![Ciclo: INICIANDO, CARREGANDO, ENCERRANDO e CONCLUIDA no caminho feliz; FALHOU só com certeza; na dúvida, PENDENTE, resolvida pela reconciliação](docs/ciclo.svg)

| De | Para | Quando | Quem faz |
|---|---|---|---|
| (nada) | INICIANDO | `POST /recargas`, se o conector não tem recarga ativa; senão, 409 | API |
| INICIANDO | CARREGANDO | 200 do `/iniciar` ou uma leitura da recarga, o que chegar primeiro | consumidor ou `/leituras` |
| INICIANDO | FALHOU | recusa clara (com defeito, ou ligado para outra recarga), ou prazo de 60 s estourado e certeza de que não ligou | consumidor |
| INICIANDO | PENDENTE (INICIANDO) | prazo de 60 s estourado e o GET também não responde | consumidor |
| CARREGANDO | ENCERRANDO | `POST /recargas/{id}/encerrar` (202) | API |
| ENCERRANDO | CONCLUIDA | o carregador confirmou que desligou, e temos a leitura de `sequencia` 0 e a `ultima`; calcula o valor | consumidor |
| ENCERRANDO | PENDENTE (ENCERRANDO) | prazo de 60 s estourado e nada confirma que desligou | consumidor |
| ENCERRANDO | PENDENTE (LEITURA_FINAL) | o conector desligou, mas a `sequencia` 0 ou a `ultima` não chegou em 3 min | consumidor |
| PENDENTE | CARREGANDO, FALHOU ou CONCLUIDA | o carregador voltou a responder, ou chegou a leitura que faltava | consumidor, chamado pela varredura |

- **Ativa** = INICIANDO, CARREGANDO, ENCERRANDO e PENDENTE. Enquanto há uma ativa, um novo pedido para o mesmo conector leva 409.
- **FALHOU só com certeza** de que o conector está desligado. Na dúvida, PENDENTE.
- **PENDENTE** é o único estado que criamos. Ele separa "não sabemos" de "falhou" e mostra o que alguém precisa olhar.
- **PENDENTE (LEITURA_FINAL)** só se resolve se a leitura que falta chegar; senão, precisa de uma pessoa. Não inventamos valor.
- **O recibo vem depois de CONCLUIDA.** Com o S3 fora do ar, a recarga termina, o conector fica livre, e o envio é tentado até dar certo.

## Onde cada regra é garantida

| Regra | Como garantimos | Onde no código |
| --- | --- | --- |
| 1. Um conector nunca tem duas recargas ativas | Índice único na coluna `conector_ativo` (NULL quando a recarga é final). O banco recusa a segunda, e a recusa vira 409 | `V1__cria_recarga_e_leitura.sql`, `RecargaService.pedir` |
| 2. O valor é o que o medidor registrou | `leituraId` único (repetida não duplica); valor = medidor da `ultima` − medidor da `sequencia` 0, então a ordem de chegada não importa | `LeituraService`, `Recarga.concluir` |
| 3. Nenhum conector ligado sem recarga ativa | Só fechamos a recarga (CONCLUIDA ou FALHOU) com certeza de que o conector desligou; na dúvida, PENDENTE, que continua ativa | `ConsumidorRecargas`, `Recarga.semNoticiaAoLigar` e `semNoticiaAoDesligar` |
| 4. Uma rede não vê nem comanda a de outra | A rede vem do `tenant_id` do JWT assinado, nunca do corpo; toda consulta filtra por ela, e o conector precisa ser da rede (`ACME-` para acme). Recarga ou conector de outra rede: 404 | `SegurancaConfig`, `RecargaService` |
| 5. Toda recarga chega ao fim ou vira pendência | O status e a hora do próximo passo (`proximaAcaoEm`) ficam no banco; a varredura retoma o que venceu, inclusive depois de reiniciar | `Varredura`, `Recarga.reservar` |

Testes das regras 1 e 2:

- **Regra 1** (`UmaRecargaAtivaPorConectorTest`): vários `POST /recargas` ao mesmo tempo no mesmo conector → um 202, o resto 409. Sem o índice, o teste falha.
- **Regra 2** (`ValorPeloMedidorTest`): leituras repetidas e fora de ordem, com a penúltima chegando depois da `ultima` → o valor é exatamente (`ultima` − `sequencia` 0) × tarifa. Se o cálculo usar a primeira ou a última leitura que chegou, o teste falha.

## Métricas

Em http://localhost:8080/actuator/prometheus, as duas que olharíamos primeiro num incidente:

| Métrica | O que conta | O que fazer se subir |
| --- | --- | --- |
| `recargas_pendentes` (por `etapa`) | Recargas que não se resolveram sozinhas no prazo | INICIANDO ou ENCERRANDO: ver se o carregador responde. LEITURA_FINAL: uma pessoa precisa tratar |
| `recibos_atrasados` | Recargas concluídas há mais de 1 minuto e ainda sem recibo | Ver se o S3 responde |

## Infraestrutura

`infra/` tem o Terraform do bucket dos recibos e da permissão mínima: a aplicação só grava
(`s3:PutObject`). Para validar, sem instalar o Terraform:

```bash
docker run --rm -v "$PWD/infra:/infra" -w /infra hashicorp/terraform:1.17 init
docker run --rm -v "$PWD/infra:/infra" -w /infra hashicorp/terraform:1.17 validate
```
