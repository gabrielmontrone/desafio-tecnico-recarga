# Decisões

## 1. Os conectores 02 e 03

No 02, o conector liga, mas a conexão cai antes de a resposta voltar. No 03, a conexão cai antes de
ligar, e ele continua desligado. Para quem chama, os dois são iguais: uma exceção sem status HTTP.
Descobri lendo o `SimuladorCarregadores.java`.

Sem resposta, não marcamos falha: perguntamos ao conector, em `GET /conectores/{id}`. Se ele está
CARREGANDO com o nosso `recargaId`, a recarga segue. Se está LIVRE, tentamos ligar de novo, por até
60 s. Se também não responde nesse prazo, ela vira PENDENTE. Marcar FALHOU sem perguntar deixaria o
02 ligado sem recarga ativa (regra 3).

No código: `ConsumidorRecargas.conferirSeLigou` decide, e `CarregadorClient` faz as chamadas.

## 2. Entre duas opções boas: quando a recarga é CONCLUIDA

As opções eram concluir só com o recibo no S3, ou assim que o valor está calculado, com o recibo à
parte. Escolhi a segunda. Na primeira, CONCLUIDA significaria "tudo entregue", mas o S3 fora do ar
prenderia um conector já desligado, e o próximo motorista levaria 409. O custo é existir recarga
CONCLUIDA sem recibo por um tempo: tentamos até conseguir, e a métrica `recibos_atrasados` avisa.

Eu mudaria se o recibo fosse exigência fiscal para liberar a cobrança.

## 3. A pior falha que ainda pode acontecer

Cobrar errado sem ninguém perceber. `POST /leituras` não pede autenticação, porque o simulador não
envia nenhuma, e o motorista conhece o `recargaId` dele. Se ele mandar uma leitura 0 falsa antes da
verdadeira, as do carregador passam a ser recusadas por conflito, e uma última falsa fecha a conta.
Testei: a recarga terminou CONCLUIDA com R$ 0,00, e o medidor registrou R$ 1,66.

As métricas não mostram isso. Os sinais são vários avisos no log de leitura recusada por conflito na
mesma recarga, e a diferença entre o valor cobrado e o registro do carregador. A correção é cada
carregador se autenticar; até lá, a rota só deveria ser acessível pela rede dos carregadores.

## 4. O que cortei

O Grafana. As duas métricas já estão em `/actuator/prometheus`, e um painel não protege nenhuma das
cinco regras. Preferi gastar o tempo nas pendências e na retomada depois de reiniciar (regra 5).

Também não há uma rota para o operador resolver pendências. A maioria se resolve quando o carregador
volta a responder, mas a que ficou sem leitura final precisa de alguém no banco. Seria o próximo passo.

## 5. Onde usei IA

Usei o Claude desde o levantamento de requisitos, que fizemos juntos antes do código: regras de
negócio, ciclo da recarga e falhas possíveis. Pedi que as sugestões seguissem padrões de mercado e
viessem com a fonte, e validei os links. Dois exemplos: os timeouts e as retentativas com espera
crescente vieram da AWS Builders' Library, e o S3Mock foi escolhido depois de comparar alternativas.

No código, o Claude escreveu a autenticação, as leituras, o cliente do carregador, a varredura, o
encerramento, o recibo e boa parte dos testes, e eu revisei. Eu escrevi o pacote de recargas, o teste
da regra 2, a publicação na fila, o consumidor que liga o conector e as métricas, e ele revisou. O
pipeline e o Terraform eu digitei a partir de um roteiro dele.

Sugestão recusada: subir só o simulador no Compose, com a aplicação fora do Docker. Recusei porque o
enunciado pede que um `docker compose up` suba tudo. Por isso a aplicação tem um Dockerfile.