# Catraca

Venda de ingressos para eventos pequenos: vitrine pública, compra com gateway de pagamento simulado, área do organizador (eventos, check-in, painel, cancelamento) e API de parceiros. Construído em modo agente, feature a feature, com especificação, contrato e avaliação independente.

> 🚧 Em construção. As seções abaixo são completadas a cada wave entregue.

## Como rodar

**Pré-requisitos:** Docker (com Docker Compose v2), Git e bash. Java não precisa: build, app e testes rodam em container.

| Ação     | Comando              |
| -------- | -------------------- |
| Subir    | `./scripts/up.sh`    |
| Derrubar | `./scripts/down.sh`  |
| Gates    | `./scripts/gates.sh` |

## Endereços

| O quê                     | Endereço                                  |
| ------------------------- | ----------------------------------------- |
| Produto (`$WEB`)          | `http://localhost:8080`                   |
| API de parceiros (`$API`) | `http://localhost:8080` (rotas em `/api/partner/...`) |
| Área do organizador       | `http://localhost:8080/organizador`       |
| Meus eventos (organizador) | `http://localhost:8080/organizador/eventos` (página de gestão de cada evento em `/organizador/eventos/{id}`) |

## Credenciais

| Conta / chave               | Usuário                        | Senha        |
| --------------------------- | ------------------------------ | ------------ |
| Organizador A               | `organizador.a@catraca.test`   | `catraca123` |
| Organizador B               | `organizador.b@catraca.test`   | `catraca123` |
| Participante (seed)         | `participante@catraca.test`    | `catraca123` |
| Chave de parceiro (`$KEY`)  | cabeçalho `X-Api-Key: catraca-parceiro-demo` | - |

## Mapa dos artefatos

| Artefato              | Caminho                                                     |
| --------------------- | ----------------------------------------------------------- |
| PRD                   | [`docs/prd.md`](docs/prd.md)                                |
| Estado do projeto     | [`docs/estado.json`](docs/estado.json)                      |
| Porta de entrada dos agentes | [`AGENTS.md`](AGENTS.md)                             |
| F01: Fundação e identidade | [`docs/features/F01-fundacao/`](docs/features/F01-fundacao/) |
| F02: Gestão de eventos     | [`docs/features/F02-eventos/`](docs/features/F02-eventos/) |
| F03: Vitrine e compra      | [`docs/features/F03-vitrine-compra/`](docs/features/F03-vitrine-compra/) |
| F04: API de parceiros      | [`docs/features/F04-api-parceiros/`](docs/features/F04-api-parceiros/) |
| F05: Check-in              | [`docs/features/F05-checkin/`](docs/features/F05-checkin/) |
| F06: Painel                | [`docs/features/F06-painel/`](docs/features/F06-painel/) |
| F07: Cancelamento          | [`docs/features/F07-cancelamento/`](docs/features/F07-cancelamento/) |

Cada pasta de feature tem `spec.md`, `plano.md`, `contrato.md` e `avaliacoes/` (relatórios).

**PRs por feature:**

| Feature | Wave | PR | Avaliação que aprovou |
| ------- | ---- | -- | --------------------- |
| F01 | W1 | [#1](https://github.com/danieldruszcz2/mba-ia-dsafio-agents-catraca/pull/1) | [`2027-01-02-av02.md`](docs/features/F01-fundacao/avaliacoes/2027-01-02-av02.md) |
| F02 | W2 | [#2](https://github.com/danieldruszcz2/mba-ia-dsafio-agents-catraca/pull/2) | [`2027-01-02-av01.md`](docs/features/F02-eventos/avaliacoes/2027-01-02-av01.md) |

**PRs da wave paralela (W4):** _a preencher_

## Decisões

_A preencher ao longo da entrega:_

- **Stack e por quê**
- **Como R07 (lotação sob concorrência) foi garantida**
- **Como a resposta assíncrona do gateway foi implementada**
- **Como a avaliação foi isolada do implementador**
