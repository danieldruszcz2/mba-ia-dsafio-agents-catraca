# Contrato F0X: <nome da feature>

Acordo entre quem implementa e quem avalia. O avaliador executa **cada item** abaixo; um item só é aprovado com evidência registrada no relatório.

## 1. Pré-requisitos de ambiente

- Clone limpo do commit avaliado, em Linux, com Docker, Git, bash e curl.
- Ambiente subido com `./scripts/up.sh` (seed carregada automaticamente).
- Variáveis usadas nos comandos:
  ```bash
  export WEB=http://localhost:8080
  export API=http://localhost:8080
  export KEY=catraca-parceiro-demo
  ```
- Contas da seed: ver seção Credenciais do README.
- Para páginas com login, use um cookie jar do curl (`-c`/`-b`), incluindo o token CSRF do formulário.

## 2. Itens verificáveis

### CT-F0X-01: <título>

- **Verifica:** CA-F0X-NN (Rxx)
- **Passos:**
  ```bash
  # comandos exatos
  ```
- **Resultado esperado:**
- **Evidência a registrar:** saída do comando / resposta HTTP / trecho do HTML / screenshot

## 3. Mapeamento critério → itens

Todo critério da feature no PRD (e todo critério cross-feature atribuído a ela) aparece aqui com pelo menos um item.

| Critério do PRD | Itens do contrato |
| --------------- | ----------------- |

## 4. Fora deste contrato

O que não é verificado aqui, e onde é verificado.
