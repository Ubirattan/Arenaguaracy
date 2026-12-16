# Arena Replay — guia do dia da instalação

O jogador aperta o botão na quadra → a TV Box guarda os últimos segundos da câmera daquele
lado, coloca a faixa dos patrocinadores e envia → o lance aparece em
**https://replayarena.netlify.app**.

```
Câmera A (192.168.18.53) ─┐
Câmera B (192.168.18.55) ─┼─ switch Intelbras ── TV Box (cabo de rede) ──► internet ──► site
Botões ── placa Arduino ── USB da TV Box ┘
```

## Já está pronto
- [x] Banco de dados (Supabase, projeto "Arena Replay", São Paulo)
- [x] Função que recebe os vídeos (`replay-ingest`, com "Verify JWT" desligado)
- [x] Site público **replayarena.netlify.app** e login de administrador
- [x] Quadra cadastrada no painel
- [ ] Logos dos patrocinadores (painel → Patrocinadores) — pode fazer antes

> Ainda não foi testado com o equipamento real. O primeiro dia é de teste: reserve umas 2 horas.

---

## Leve no dia
- A TV Box **Proeletronic SmartPro PROSB-3000** + fonte + controle
- Um **cabo de rede** (uns 2 m) para ligar a TV Box no switch
- Um **pendrive**
- Um **computador com Windows** na rede da quadra, com o **IP Utility** (Intelbras) e o
  **Arduino IDE** (arduino.cc/en/software) instalados
- Chave para abrir a cúpula das câmeras e uma **escada**
- Um cabo **USB** para ligar a placa dos botões no computador (o mesmo que hoje vai na TV Box antiga)

## Ordem do dia (resumo)
1. Cadastrar a TV Box no painel e baixar o arquivo
2. Instalar o app na TV Box nova
3. Resetar as câmeras e criar a senha nova ⚠️ *a partir daqui a Replay Sports para*
4. Colocar a senha das câmeras na TV Box e testar
5. Gravar o programa novo na placa dos botões e ligar na TV Box nova
6. Teste final na quadra

---

## 1. Cadastrar a TV Box no painel (computador ou celular)
1. Entre em **replayarena.netlify.app → Administração**.
2. Em **Quadras e TV Box**, toque em **Cadastrar TV Box**.
3. Toque em **Baixar arena-replay.json** e guarde o arquivo no pendrive.
   A chave aparece **uma vez só**. Se perder, apague a TV Box no painel e cadastre de novo.
4. O arquivo já vem com os IPs das câmeras (192.168.18.53 e 192.168.18.55) e usuário `admin`.
   **A senha das câmeras não vai no arquivo** — você digita direto na TV Box (passo 4).
5. Copie também para o pendrive o app: **ArenaReplay.apk**
   (no GitHub: `replay/apk/ArenaReplay.apk` → botão de download).

## 2. Instalar o app na TV Box
1. Ligue a TV Box na TV, na tomada e **no switch com o cabo de rede**.
2. Faça a configuração inicial do Android (idioma, data/hora automática).
3. Coloque o pendrive, abra o **gerenciador de arquivos** e toque em **ArenaReplay.apk**.
4. Se pedir, permita **instalar apps de fontes desconhecidas** e instale.
5. Abra o **Arena Replay → Configurações → Importar arquivo arena-replay.json** e escolha o arquivo do pendrive.

## 3. Resetar as câmeras e criar a senha nova
⚠️ No momento do reset a **Replay Sports para de funcionar**. Faça só depois de combinar com eles.

Antes de resetar, uma última tentativa: na página de login da câmera (IP Utility → **Web**),
clique em **Esqueci a senha**. O código vai para o e-mail cadastrado pelo instalador.

Para cada câmera (comece pela 192.168.18.53):
1. Com a câmera **ligada**, abra a cúpula.
2. Aperte e segure o botão **RESET** da placa por uns **15 segundos**; a câmera reinicia.
3. No computador, abra o **IP Utility** → **Atualizar busca**. Ela aparece como **"Não inicializado"**.
4. Marque a câmera → **Inicializar** → crie a **senha nova** (a mesma para as duas).
   **Anote a senha num lugar seguro.** Se pedir e-mail de recuperação, coloque o seu.
5. Veja o IP. Se mudou, use **Alterar IP** e deixe:
   - lado A: **192.168.18.53**
   - lado B: **192.168.18.55**
   (máscara 255.255.255.0; gateway igual ao que já estava — o IP Utility mostra)
6. Teste: no IP Utility clique em **Web**, entre com `admin` e a senha nova. Apareceu a imagem? ✅
7. Feche a cúpula e faça a outra câmera.

## 4. Colocar a senha na TV Box e testar
1. No Arena Replay → **Configurações**, em **Câmera A** e **Câmera B**, digite a **senha nova**
   (usuário `admin`).
2. Toque em **Salvar e reiniciar**.
3. Na tela principal, as câmeras devem aparecer como conectadas.
4. Toque em **Lance câmera A**. Em até 1 minuto o lance deve aparecer no site
   (replayarena.netlify.app → escolha a quadra e o dia de hoje → Buscar lances).
5. Repita com **Lance câmera B**.

Se a câmera não conectar: confira IP e senha. Se o lance não aparecer no site: confira a
internet da TV Box e o painel (a TV Box aparece "online" em Quadras e TV Box).

## 5. Placa dos botões
A placa (Arduino Nano) precisa receber o programa do Arena Replay. **Isso apaga o programa da
Replay Sports da placa.**
1. Ligue a placa no **computador** pelo cabo USB.
2. Abra o **Arduino IDE** e o arquivo `replay/firmware/arena_replay_botoes/arena_replay_botoes.ino`
   (baixe do GitHub).
3. Em **Ferramentas**: Placa **Arduino Nano**; Processador **ATmega328P (Old Bootloader)**;
   Porta: a que apareceu ao ligar a placa (COM3, COM4...).
4. Clique em **Carregar** (seta →). Se der erro, troque o processador para **ATmega328P** e tente de novo.
   Se o computador não reconhecer a placa, instale o driver **CH340**.
5. Ligue a placa na **USB da TV Box nova** e aceite a permissão que aparecer.
6. No app: **Configurações → Aprender botão A** → aperte o botão do lado A na quadra.
   Depois **Aprender botão B** → aperte o botão do lado B. **Salvar e reiniciar**.

## 6. Teste final
- Aperte o botão de cada lado da quadra e confira o lance no site, com a faixa dos patrocinadores.
- Desligue a TV Box da tomada e ligue de novo: o Arena Replay deve abrir sozinho.
- Deixe a TV Box em lugar ventilado, longe do sol, sempre no cabo de rede.

---

## Para o programador
- App Android: `replay/android` (`gradle :app:testDebugUnitTest :app:assembleRelease`, Android SDK 35 e ffmpeg para o teste).
- Banco: `supabase/INSTALAR_BANCO.sql` (gerado por `supabase/gerar_instalador.sh`).
- Função: `supabase/functions/replay-ingest` (JWT desligado; o aparelho usa o cabeçalho `x-device-token`).
- Site em modo "só replay": `VITE_APP_MODE=replay` no `.env.production`.
