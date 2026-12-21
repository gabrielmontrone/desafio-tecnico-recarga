# Decisões

> Em construção: as perguntas 3 e 4 serão respondidas depois da implementação.

## 1. Os conectores 02 e 03

No 02, o comando de ligar funciona: o conector liga, mas a conexão cai antes da resposta voltar.
No 03, a conexão cai antes de ligar, e o conector continua desligado. Para quem chama, os dois
são iguais: uma exceção sem status HTTP. Descobri lendo o `SimuladorCarregadores.java`
(no 02 ele liga antes de derrubar a conexão; no 03 só derruba).

Sem resposta, não marcamos falha: a recarga continua em INICIANDO e consultamos
`GET /conectores/{id}`. Se ele responde CARREGANDO com o nosso `recargaId`, a recarga está
carregando; se responde LIVRE, tentamos o `/iniciar` de novo, com prazo de 60 s. Uma leitura que
chegue antes também prova que ligou. Na retentativa, 409 `JA_CARREGANDO` com o nosso id é sucesso:
tratar como falha deixaria o 02 ligado com a recarga em FALHOU (regra 3).

Onde no código: *(a preencher)*

## 2. Entre duas opções boas: quando a recarga é CONCLUIDA

CONCLUIDA só depois de o recibo estar no S3, ou CONCLUIDA quando o valor está calculado, com o
recibo à parte. Decidi pelo recibo à parte. A primeira faz CONCLUIDA significar "tudo entregue",
mas com o S3 fora do ar a recarga ficaria em ENCERRANDO, que é ativa, e um novo pedido para o
conector, mesmo desligado, levaria 409. Com o recibo à parte, a recarga não para por causa do S3.
O custo é uma recarga CONCLUIDA poder ficar sem recibo por um tempo, vigiada pela métrica de recibos
pendentes. O recibo não é copiado no banco porque pode ser gerado de novo a partir da recarga.

O que me faria mudar: o recibo ser exigência fiscal para liberar a cobrança.

## 3. A pior falha que ainda pode acontecer

*(depois da implementação)*

## 4. O que cortei

*(depois da implementação)*

## 5. Onde usei IA

Usei IA (Claude) como par de programação: para discutir alternativas, revisar o que eu escrevi e
pesquisar ferramentas. O código e as decisões são meus, e conduzi o trabalho em passos pequenos.

Sugestão recusada: a IA propôs subir só o simulador no Compose, apontando para
`host.docker.internal`, com a aplicação rodando fora do Docker. Recusei porque o enunciado pede que
um `docker compose up` suba tudo: o atalho servia para desenvolver, não para a entrega. Com isso, a
aplicação ganhou um Dockerfile próprio, e os serviços se chamam pelo nome na rede do Compose.

Sugestão corrigida: no começo, a IA propôs a arquitetura e o modelo de dados completos de uma vez.
Preferi subir a infraestrutura primeiro e decidir cada parte só quando chegasse nela, para não
projetar o que o desafio não pede.