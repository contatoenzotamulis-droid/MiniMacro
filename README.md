# MiniMacro

Gravador de macros para Android no estilo do TinyTask: grava seus toques na tela e
repete depois, com painel flutuante por cima de qualquer app ou jogo.

## O que ele faz

| TinyTask (Windows) | MiniMacro (Android) |
|---|---|
| Rec | ● grava toques, arrastos e multitoque |
| Play | ▶ reproduz |
| Continuous / repetir N vezes | ⚙ repetições de 1 a 9999 ou ∞ (sem fim) |
| Play speed | ⚙ velocidade 0,5x, 1x, 2x, 4x, 8x |
| Save / Open | ≡ salvar e abrir macros |
| Janela pequena sempre no topo | Painel flutuante (arraste por ⋮⋮, toque para recolher) |
| Compilar para .exe | Não existe equivalente no Android |

Durante a reprodução a tela fica ligada, para o farm não parar quando o celular
tentar apagar a tela.

## Como gerar o APK

O projeto não tem dependências externas, então compila rápido.

### Opção A: Android Studio no PC (recomendada)

1. Instale o Android Studio e abra a pasta `MiniMacro` (File > Open).
2. Espere a sincronização terminar. Se ele sugerir atualizar o "Android Gradle Plugin",
   pode aceitar ou ignorar.
3. No celular, ative **Opções do desenvolvedor > Depuração USB** e conecte o cabo.
4. Clique em **Run ▶**. O app é compilado e instalado direto no celular.

Instalar pelo cabo (ADB) é o caminho com menos atrito no Brasil hoje; veja "Instalação" abaixo.

Se preferir só o arquivo: menu **Build > Build APK(s)** (em versões novas,
"Generate App Bundles or APKs"). O APK sai em `app/build/outputs/apk/debug/app-debug.apk`.

### Opção B: GitHub (sem instalar nada)

1. Crie um repositório no GitHub e envie **todo o conteúdo** desta pasta, incluindo a
   pasta `.github`.
2. Abra a aba **Actions** e espere o "Gerar APK" terminar (uns 2 a 4 minutos).
3. O `MiniMacro.apk` aparece em **Releases**. Dá para baixar direto pelo celular.

Cada build do GitHub é assinado com uma chave nova. Para instalar uma versão mais nova
por cima, desinstale a anterior antes.

## Instalação

- **Verificação de desenvolvedor (Brasil):** desde 30/09/2026 o Android bloqueia, em
  aparelhos certificados, a instalação de apps de desenvolvedores não verificados. Um APK
  compilado por você cai nessa regra. Saídas oficiais:
  - instalar pelo cabo com ADB / Android Studio (sem espera);
  - o "fluxo avançado": Opções do desenvolvedor > "Apps de desenvolvedores não
    verificados", reiniciar, esperar 24 h (uma vez por aparelho) e confirmar.
  - Detalhes: https://developer.android.com/developer-verification
- **Acessibilidade bloqueada:** em apps instalados por fora da loja, o Android esconde o
  botão de ativar. Vá em Configurações > Apps > MiniMacro > menu ⋮ > **Permitir
  configurações restritas** e depois ative em Acessibilidade.

## Como usar

1. Abra o MiniMacro e toque em **Ativar em Acessibilidade**. Ligue o serviço.
2. Abra o jogo. O painel fica por cima.
3. Toque em ● e faça o que quer repetir. Toque em ■ para terminar.
4. Em ⚙ escolha quantas vezes repetir (∞ para farm AFK) e a velocidade.
5. Toque em ▶. Para parar, ■.
6. Em ≡ salve o macro para usar depois. Renomear e excluir ficam na tela do app.

## Em emulador com mouse (BlueStacks e parecidos)

- Em cima do painel e durante a gravação o app desenha o próprio cursor: uma bolinha
  branca que acompanha o mouse e fica vermelha ao clicar. O cursor do jogo some nessas
  horas porque o jogo deixa de receber o movimento do mouse.
- Durante a gravação o clique chega ao jogo um instante depois de soltar o botão.
- Durante a reprodução, evite mexer o mouse dentro da janela do emulador: em versões
  antigas do Android o movimento do mouse cancela o toque que o macro está fazendo.
  Com o emulador minimizado ou com você usando outra janela isso não acontece.
- Para atualizar o app, desinstale a versão anterior antes (cada build tem uma assinatura
  diferente) e ative de novo em Acessibilidade.

## Limitações (são do Android, não dá para contornar sem root)

- **Gravação com um pequeno atraso.** O Android não deixa um app ver toques feitos em
  outro app. Enquanto grava, uma camada transparente recebe o toque e o repassa ao jogo
  logo depois que você solta o dedo. Por isso:
  - toque com calma: toques muito rápidos em sequência (mais de ~3 por segundo) podem
    não ser gravados. Grave devagar e acelere na reprodução;
  - segurar o analógico durante a gravação só move o personagem depois que você solta.
- **Arrastos têm velocidade constante.** O caminho do dedo é repetido certinho, mas com
  velocidade uniforme do começo ao fim.
- **Um gesto pode durar no máximo 60 segundos** e ter até 10 dedos.
- **Só toques na tela.** Botões físicos e teclado não são gravados.
- **Mesma orientação.** Reproduza com a tela na mesma posição (deitada/em pé) em que gravou.

## Aviso

Alguns jogos proíbem macros nas regras e podem punir a conta. Confira as regras do jogo
antes de deixar farmando.

## Privacidade

O app não pede permissão de internet, não lê o conteúdo da tela e guarda os macros só
na pasta privada dele.
