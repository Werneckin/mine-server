# Fogueira 🔥

_(antigo Mine Server)_

O servidor da galera: abre seu servidor de Minecraft (Vanilla, Forge, NeoForge ou Fabric) com um clique.

## Jeito fácil: instalador
1. Baixe o **Fogueira-Instalador.exe** na página de versões do GitHub.
2. Dê dois cliques. Se o Windows mostrar "O Windows protegeu o computador", clique em **Mais informações** e em **Executar assim mesmo**.
3. Pronto: a Fogueira fica no menu Iniciar e na área de trabalho. Não precisa instalar Java e ela se atualiza sozinha.

## Sem instalar (pasta com MineServer.jar)
1. Deixe a pasta assim, com tudo junto:
   ```
   MineServer.jar
   lib/flatlaf-3.8.jar
   iniciar.bat
   ```
2. Dê dois cliques em **MineServer.jar** (ou em **iniciar.bat**).
   Precisa do Java 17 ou mais novo, o mesmo que o Minecraft 1.20.1 usa.

Se faltar a pasta `lib`, o app abre igual, só que com um tema escuro mais simples.

## Como compilar de novo (se mexer no MineServer.java)
Rode **compilar.bat**. Ele baixa o FlatLaf se faltar, compila e gera um MineServer.jar novo.
Ou na mão:
```
javac -encoding UTF-8 -d build MineServer.java
jar cfm MineServer.jar manifest.txt -C build .
```
(`manifest.txt` com `Main-Class: MineServer` e `Class-Path: lib/flatlaf-3.8.jar`.)

## O que tem de novo
- Tela de abertura animada.
- **NeoForge e Fabric** (versão 2.1): em Tipo de servidor escolha NeoForge ou Fabric. Deixe a versão do carregador em branco para usar a mais nova. O Escolher Minecraft aberto também reconhece jogos NeoForge e Fabric. No Fabric, mods marcados como "só cliente" ficam de fora sozinhos.
- **Liberar Bedrock** (aba Servidor): em Vanilla 1.20.5+ o servidor roda em Paper com Geyser, Floodgate e ViaVersion. Em NeoForge e Fabric o app instala Geyser e Floodgate como mods (e a Fabric API no Fabric), mas só na versão do Minecraft que o Geyser suporta, normalmente a mais nova. Quem joga no celular/console entra com o IP e a porta Bedrock (UDP 19132) mostrados em Endereços. Não funciona com Forge.
- **Jogadores** (aba Jogadores, versão 2.2): lista de quem está online, com Expulsar, Banir, Dar/Tirar OP, Pôr na whitelist e Mudar modo de jogo. Embaixo ficam a whitelist (com a opção de ligar/desligar), os administradores (OP) e os banidos, cada um com campo para adicionar e botão para remover. Mudanças precisam do servidor rodando.
- **Desempenho** (aba Desempenho, versão 2.3): TPS, RAM e CPU do servidor ao vivo, com gráfico dos últimos 10 minutos e um resumo no topo da janela. Quando o servidor trava (TPS baixo ou "Can't keep up"), aparece um aviso com dicas. O TPS é medido em Forge, NeoForge e Minecraft 1.20.3+; nas versões mais antigas só aparecem RAM, CPU e os avisos de atraso.
- **Backup agendado** (aba Loadouts, versão 2.3): "Fazer backup a cada X minutos enquanto o servidor estiver rodando", guardando só os últimos N (os mais antigos são apagados sozinhos). Pula o backup se ninguém jogou desde o último e mostra a hora do próximo.
- **Mods** (aba Mods, versão 2.4): procura mods no Modrinth já filtrando pelo seu carregador e versão do Minecraft e instala com um clique (junto com as dependências) na pasta de mods do loadout. Mostra quais já estão instalados e quais são só do jogo. Também lista os mods da pasta e remove (vão para a pasta mods-removidos). CurseForge não entra porque exige chave própria.
- **Rede virtual / NordVPN Meshnet** (versão 2.5): em Endereços aparece a linha "Rede virtual (VPN)" com o IP do seu PC no NordVPN Meshnet, Radmin, ZeroTier ou Tailscale. É o endereço que funciona sem abrir porta (o amigo precisa estar na mesma rede virtual). O IP da rede local não se confunde mais com o da VPN, e a linha Internet avisa quando não vai funcionar (CGNAT ou porta fechada).
- **Atualização automática** (versão 2.5): ao abrir, o app confere se saiu versão nova no GitHub, mostra o que mudou e, com um clique, baixa, troca o MineServer.jar e reabre. Também tem o botão **Procurar atualização** na aba Servidor.
- **Túnel playit.gg** (versão 2.6): marque "Túnel playit.gg" na aba Servidor. Quando o servidor fica online, o app baixa o playit, liga o túnel e mostra em Endereços um endereço que funciona de qualquer lugar, sem abrir porta e sem VPN (com Bedrock liberado, cria também o endereço Bedrock). Na primeira vez abre o site do playit.gg para criar uma conta grátis e aprovar a Fogueira. Funciona no Windows e no Linux.
- **Instalador** (versão 3.0): `Fogueira-Instalador.exe` com Java embutido, atalhos e desinstalador, sem pedir administrador.
- **Novo nome e visual** (versão 2.11): o Mine Server agora se chama **Fogueira**, com ícone de fogueira, tons de brasa e faíscas subindo no topo. O arquivo continua `MineServer.jar`, então atalhos, configurações, loadouts e a atualização automática continuam funcionando.
- **Opções bloqueadas quando não funcionam** (versão 2.10): Bedrock fica desmarcado e apagado no Forge, no Vanilla antes do 1.20.5 e no NeoForge/Fabric em versões que o Geyser não aceita (com um botão para trocar para a versão que funciona). NeoForge antes do 1.20.1 e Fabric antes do 1.14 mostram o aviso e não deixam iniciar. Diagnóstico de conexão só com o servidor ligado. Com Bedrock em servidor com mods, aparece o aviso de que blocos e itens de mods aparecem errado no Bedrock.
- **Importar modpack** (versão 2.10, abas Loadouts e Mods): abre um .mrpack do Modrinth (baixa os mods sozinho, sem os só de cliente), um Server Pack (.zip com a pasta mods) ou o .zip exportado do CurseForge. O .zip do CurseForge não traz os mods; se o modpack estiver instalado no app do CurseForge, a Fogueira usa os mods de lá.
- **Java automático** (versão 2.9): se o servidor precisa de um Java que você não tem (8, 17 ou 21), o app baixa sozinho (Eclipse Temurin) e guarda em `.servidor-minecraft/java`. Corrigido: Minecraft 1.20.5+ Vanilla não abria quando o app rodava no Java 17.
- **Verificar tudo** (versão 2.9, botão no topo): confere versão, Java, memória, porta, rede virtual, túnel, mods repetidos, mods de outro carregador ou de outra versão e espaço em disco, e mostra o que está ok e o que precisa resolver.
- **Diagnóstico de crash** (versão 2.9): quando o servidor cai, o app explica em português o que aconteceu (Java errado, pouca memória, porta ocupada, mod faltando, mod repetido, mod de outra versão, mod só de cliente, mundo com problema) e oferece um botão para resolver.
- **Exportar relatório** (versão 2.9, no console): gera um .zip com as configurações, a verificação, o console e os logs do servidor para mandar a quem te ajuda. Não inclui senhas nem a chave do túnel.
- **Teste automático**: a cada versão nova, o GitHub monta e liga servidores Vanilla, Paper+Geyser, Forge (1.16.5 e 1.20.1), NeoForge e Fabric de verdade no Windows. A versão só é publicada se todos ligarem.
- **Visual novo da aba Servidor** (versão 2.8): no topo aparece o **Endereço para os amigos**, o melhor endereço do momento (túnel, depois NordVPN/rede virtual, depois rede local) com um botão **Copiar** grande. As opções ficam em blocos (Jogo e Conexão) e as pouco usadas (Java, pasta dos servidores, atualização) em **Opções avançadas**. Botões que não servem no momento ficam apagados, o console começa menor (botão **Expandir**) e as janelas de aviso seguem o visual do app.
- **Pacote pros amigos** (versão 2.7): botão **Pacote pros amigos...** nas abas Loadouts e Mods. Gera um .zip com os mods do jogo (os só de servidor ficam de fora), as configurações do modpack, o instalador do Forge/NeoForge/Fabric e um arquivo **COMO ENTRAR.txt** com o passo a passo e os endereços para entrar (túnel, rede virtual e rede local). É só mandar o zip para os amigos.
- **Loadouts** (aba Loadouts): cada loadout guarda um mundo (novo ou um mapa seu) com a versão, o Forge, os mods e as regras. Clique em **Jogar** para carregar e iniciar. Cada loadout tem sua pasta de backups (`ServidoresMinecraft/Backups/<nome>`), com backup automático ao parar o servidor e **Restaurar o backup escolhido**. A antiga aba Mapa virou **Regras**.
- **Escolher o Minecraft aberto:** ao abrir o app, aparece a lista dos jogos abertos (instância, versão, Forge, quantidade de mods, Java e RAM). Ao escolher um, o app preenche a versão, o Forge, a pasta de mods, os mapas e o Java do servidor (o mesmo do jogo). Também dá para abrir pelo botão **Escolher Minecraft aberto...** ou clicar em **Configurar manualmente**. Se o jogo não aparecer, marque **Mostrar todos os programas abertos** e escolha o jogo (costuma ser `javaw.exe`, com o título "Minecraft...").
- Visual escuro novo, com cabeçalho, status (Parado, Iniciando, Online), jogadores online, tempo online e horário do último salvamento.
- Botão **Salvar agora** (ou **Ctrl+S**): manda `save-all flush` e avisa quando o servidor confirmar.
- Console colorido: erros em vermelho, avisos em amarelo, jogadores em roxo.
- **Sugestões no console:** enquanto você digita, aparecem comandos (inclusive os dos mods, lidos do servidor quando ele fica online), opções do comando, jogadores online e seletores (@a, @p...). **Tab** ou clique completa, **↑/↓** escolhem, **Esc** fecha. Sem sugestões abertas, **↑/↓** navegam no histórico de comandos.
- Avisos na tela quando o servidor fica online e quando alguém entra.

Suas configurações, perfis e backups do app antigo continuam valendo.
