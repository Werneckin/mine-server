import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.*;
import java.net.*;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.text.SimpleDateFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Fogueira (antigo Mine Server) — launcher de servidor de Minecraft (antigo "Servidor Minecraft Rápido")
 *
 * - Detecta a versão do Minecraft (Java Edition) que está aberto no computador
 * - Baixa o server.jar oficial da Mojang para essa versão (verificando o SHA-1)
 * - Inicia o servidor e mostra o IP e a porta para conexão
 *
 * Requisitos: Java 11 ou superior (versões novas do Minecraft exigem Java 17 ou 21).
 * Rodar:      java -jar MineServer.jar   (ou use compilar.bat / iniciar.bat)
 * Visual:     usa FlatLaf se lib/flatlaf-3.8.jar estiver no classpath; sem ele, usa Nimbus escuro.
 */
public class MineServer extends JFrame {

    private static final String MANIFESTO = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final int PORTA_PADRAO = 25565;

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    /** id da versão -> URL do JSON da versão (todas as versões, incluindo snapshots). */
    private final Map<String, String> versoes = new LinkedHashMap<>();
    private volatile File pastaBase = new File(System.getProperty("user.home"), "ServidoresMinecraft");
    private volatile long inicioMs;
    private volatile String javaManual = "";
    private final JTextField javaField = new JTextField();
    private final JButton javaBtn = new JButton("Escolher...");
    private final JTextField pastaField = new JTextField();
    private final JButton pastaBtn = new JButton("Escolher...");
    private final JButton abrirPastaBtn = new JButton("Abrir pasta do servidor");
    private final JButton diagBtn = new JButton("Diagnóstico de conexão");
    private volatile int portaAberta = -1;

    private final JComboBox<String> versaoBox = new JComboBox<>();
    private final JSpinner portaSpin = new JSpinner(new SpinnerNumberModel(PORTA_PADRAO, 1024, 65535, 1));
    private final JSpinner ramSpin = new JSpinner(new SpinnerNumberModel(2048, 512, 65536, 512));
    private final JComboBox<String> tipoBox =
            new JComboBox<>(new String[]{"Vanilla (sem mods)", "Forge (com mods)", "NeoForge (com mods)",
                    "Fabric (com mods)"});
    private final JLabel carregadorLbl = new JLabel("Versão do Forge:");
    static final String[] TIPOS = {"vanilla", "forge", "neoforge", "fabric"};
    static final String[] NOMES_CARREGADOR = {"", "Forge", "NeoForge", "Fabric"};

    private int tipo() {
        return Math.max(0, tipoBox.getSelectedIndex());
    }

    static int indiceTipo(String t) {
        for (int i = 0; i < TIPOS.length; i++) if (TIPOS[i].equals(t)) return i;
        return 1; // perfis antigos: "forge"
    }

    /** "Forge 47.2.0", "NeoForge 21.1.77", "Fabric 0.16.10" ou "sem mods". */
    static String rotuloTipo(Properties p) {
        int t = "vanilla".equals(p.getProperty("tipo")) ? 0 : indiceTipo(p.getProperty("tipo"));
        if (t == 0) return "(sem mods)";
        String v = p.getProperty("forge", "");
        return "+ " + NOMES_CARREGADOR[t] + " " + (v.isBlank() ? "recomendado" : v);
    }
    private final JTextField forgeField = new JTextField();
    private final JTextField modsField = new JTextField();
    private final JButton modsBtn = new JButton("Escolher...");
    private final JCheckBox pularClienteChk =
            new JCheckBox("Não copiar mods que só funcionam no cliente (recomendado)", true);
    private final JCheckBox pirataChk = new JCheckBox(
            "Aceitar Minecraft não original (online-mode=false)", true);
    private final JButton detectarBtn = new JButton("Escolher Minecraft aberto...");
    private final JButton iniciarBtn = new Botao("Iniciar servidor", BRASA, Icone.PLAY);
    private final JButton pararBtn = new Botao("Parar", VERMELHO, Icone.PARAR);
    private final JLabel statusLabel = new JLabel("Parado");
    private final JTextField localField = campo();
    private final JTextField lanField = campo();
    private final JTextField publicoField = campo();
    private final JTextField vpnField = campo();
    private final JTextPane console = new JTextPane();
    private final JTextField comandoField = new JTextField();

    private volatile Process servidor;

    // ------------------------------------------------------------------ UI

    public MineServer() {
        super("Fogueira");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                sair();
            }
        });

        versaoBox.setEditable(true);
        pararBtn.setEnabled(false);
        // Largura fixa: caminhos compridos não podem alargar a janela.
        for (JTextField t : new JTextField[]{forgeField, modsField, javaField, pastaField, localField, lanField,
                publicoField, mapaCaminhoField, mundoNomeField, seedField, motdField}) {
            t.setColumns(24);
        }

        JPanel jogo = new JPanel(new GridBagLayout());
        jogo.setBorder(cartao("Jogo"));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 6, 4, 6);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;

        c.gridx = 0; c.gridy = 0; c.weightx = 0;
        jogo.add(rotuloForm("Versão do Minecraft:"), c);
        c.gridx = 1; c.weightx = 1;
        jogo.add(versaoBox, c);
        c.gridx = 2; c.weightx = 0;
        jogo.add(detectarBtn, c);

        c.gridx = 0; c.gridy = 1;
        jogo.add(rotuloForm("Tipo de servidor:"), c);
        c.gridx = 1;
        jogo.add(tipoBox, c);

        forgeField.setToolTipText("Ex.: 47.2.0. Deixe em branco para usar a versão recomendada do Forge.");
        c.gridx = 0; c.gridy = 2;
        jogo.add(carregadorLbl, c);
        c.gridx = 1;
        jogo.add(forgeField, c);

        c.gridx = 0; c.gridy = 3;
        jogo.add(rotuloForm("Pasta de mods:"), c);
        c.gridx = 1;
        jogo.add(modsField, c);
        c.gridx = 2;
        jogo.add(modsBtn, c);

        c.gridx = 1; c.gridy = 4;
        jogo.add(pularClienteChk, c);

        c.gridx = 0; c.gridy = 5;
        jogo.add(rotuloForm("Memória (MB):"), c);
        c.gridx = 1;
        jogo.add(ramSpin, c);

        avisoTipoLbl.setForeground(AMARELO);
        avisoTipoLbl.setVisible(false);
        c.gridx = 1; c.gridy = 6; c.gridwidth = 2;
        jogo.add(avisoTipoLbl, c);
        c.gridwidth = 1;

        JPanel conexao = new JPanel(new GridBagLayout());
        conexao.setBorder(cartao("Conexão"));
        c.gridx = 0; c.gridy = 0;
        conexao.add(rotuloForm("Porta:"), c);
        c.gridx = 1; c.weightx = 1;
        conexao.add(portaSpin, c);
        c.gridx = 2; c.weightx = 0;
        conexao.add(diagBtn, c);

        c.gridx = 1; c.gridy = 1;
        JPanel opcoes = new JPanel();
        opcoes.setLayout(new BoxLayout(opcoes, BoxLayout.Y_AXIS));
        opcoes.add(pirataChk);
        opcoes.add(bedrockChk);
        bedrockMotivoLbl.setFont(fonteBase().deriveFont(12f));
        bedrockMotivoLbl.setBorder(BorderFactory.createEmptyBorder(0, 24, 2, 0));
        bedrockMotivoLbl.setVisible(false);
        opcoes.add(bedrockMotivoLbl);
        bedrockUsarBtn.putClientProperty("JButton.buttonType", "borderless");
        bedrockUsarBtn.setForeground(BRASA_CLARA);
        bedrockUsarBtn.setVisible(false);
        bedrockUsarBtn.setToolTipText("Troca a versão do Minecraft do servidor (os mods precisam ser dessa versão)");
        bedrockUsarBtn.addActionListener(e -> {
            Object alvo = bedrockUsarBtn.getClientProperty("alvo");
            if (alvo != null) {
                versaoBox.getEditor().setItem(String.valueOf(alvo));
                atualizarCompatibilidade();
            }
        });
        JPanel usarLinha = new JPanel(new FlowLayout(FlowLayout.LEFT, 16, 0));
        usarLinha.add(bedrockUsarBtn);
        usarLinha.setAlignmentX(0f);
        opcoes.add(usarLinha);
        bedrockChk.addActionListener(e -> atualizarCompatibilidade());
        opcoes.add(tunelChk);
        tunelChk.setToolTipText("<html>Cria um endereço público grátis no playit.gg (funciona mesmo com CGNAT, sem mexer no roteador).<br>"
                + "Na primeira vez abre o site para você criar uma conta grátis e aprovar a Fogueira.<br>"
                + "Se o Bedrock estiver liberado, cria também o endereço Bedrock.</html>");
        pirataChk.setToolTipText("<html>Deixa entrar quem usa Minecraft pirata/não original.<br>"
                + "Qualquer um pode usar qualquer nome, então só passe o endereço para quem você conhece.</html>");
        conexao.add(opcoes, c);

        JPanel enderecos = new JPanel(new GridBagLayout());
        addLinha(enderecos, 0, "Neste computador:", localField);
        addLinha(enderecos, 1, "Rede local (mesmo Wi-Fi):", lanField);
        addLinha(enderecos, 2, "Rede virtual (VPN):", vpnField);
        vpnField.setToolTipText("<html>Endereço do seu PC na rede virtual (NordVPN Meshnet, Radmin, ZeroTier, Tailscale).<br>"
                + "Funciona em qualquer internet, sem abrir porta: seu amigo precisa estar na mesma rede virtual<br>"
                + "(no NordVPN: Meshnet ligado, vocês dois conectados e \"permitir tráfego de entrada\" liberado para ele).</html>");
        addLinha(enderecos, 3, "Túnel (de qualquer lugar):", tunelField);
        tunelField.setToolTipText("Endereço do túnel playit.gg: funciona de qualquer internet, sem abrir porta.");
        addLinha(enderecos, 4, "Internet (só se a porta abrir):", publicoField);
        publicoField.setToolTipText("<html>Só funciona se a porta abrir no roteador e a sua operadora não usar CGNAT.<br>"
                + "O Diagnóstico de conexão diz se funciona na sua internet.</html>");
        addLinha(enderecos, 5, "Bedrock (celular/console):", bedrockField);
        bedrockField.setToolTipText("No Bedrock: Jogar > Servidores > Adicionar servidor. Use este IP e esta porta.");
        JLabel todos = new JLabel("Todos os endereços");
        todos.setFont(fonteBase().deriveFont(Font.BOLD, 12.5f));
        todos.setForeground(COR_SUAVE);
        todos.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, COR_BORDA),
                BorderFactory.createEmptyBorder(10, 6, 2, 6)));
        c.gridx = 0; c.gridy = 2; c.gridwidth = 3; c.insets = new Insets(10, 0, 0, 0);
        conexao.add(todos, c);
        c.gridy = 3; c.insets = new Insets(0, 0, 0, 0);
        conexao.add(enderecos, c);
        c.gridwidth = 1; c.insets = new Insets(4, 6, 4, 6);

        JPanel avancado = new JPanel(new GridBagLayout());
        avancado.setBorder(cartao("Avançado"));
        javaField.setToolTipText("Deixe em branco para o app procurar o Java certo sozinho.");
        c.gridx = 0; c.gridy = 0;
        avancado.add(rotuloForm("Java do servidor (opcional):"), c);
        c.gridx = 1; c.weightx = 1;
        avancado.add(javaField, c);
        c.gridx = 2; c.weightx = 0;
        avancado.add(javaBtn, c);
        c.gridx = 0; c.gridy = 1;
        avancado.add(rotuloForm("Pasta dos servidores:"), c);
        c.gridx = 1;
        avancado.add(pastaField, c);
        c.gridx = 2;
        avancado.add(pastaBtn, c);
        JPanel botoes = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        botoes.add(abrirPastaBtn);
        JButton atualizarAppBtn = new JButton("Procurar atualização");
        atualizarAppBtn.setToolTipText("Vê se saiu uma versão nova da Fogueira");
        atualizarAppBtn.addActionListener(e -> procurarAtualizacao(true));
        botoes.add(atualizarAppBtn);
        c.gridx = 0; c.gridy = 2; c.gridwidth = 3;
        avancado.add(botoes, c);
        c.gridwidth = 1;

        boolean mostrarAvancado = PREFS.getBoolean("ui.avancado", false);
        avancado.setVisible(mostrarAvancado);
        JButton avancadoBtn = new JButton(mostrarAvancado ? "▾  Esconder opções avançadas" : "▸  Opções avançadas (Java, pasta dos servidores, atualização)");
        avancadoBtn.putClientProperty("JButton.buttonType", "borderless");
        avancadoBtn.setForeground(COR_SUAVE);
        avancadoBtn.addActionListener(e -> {
            boolean v = !avancado.isVisible();
            avancado.setVisible(v);
            PREFS.putBoolean("ui.avancado", v);
            avancadoBtn.setText(v ? "▾  Esconder opções avançadas" : "▸  Opções avançadas (Java, pasta dos servidores, atualização)");
            avancado.revalidate();
            if (v) SwingUtilities.invokeLater(() -> avancado.scrollRectToVisible(new Rectangle(0, 0, 10, avancado.getHeight())));
        });

        JPanel norte = new JPanel(new GridBagLayout());
        norte.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        GridBagConstraints n = new GridBagConstraints();
        n.gridx = 0; n.weightx = 1; n.fill = GridBagConstraints.HORIZONTAL; n.anchor = GridBagConstraints.NORTH;
        n.gridy = 0; norte.add(montarDestaque(), n);
        n.gridy = 1; norte.add(jogo, n);
        n.gridy = 2; norte.add(conexao, n);
        n.gridy = 3; n.fill = GridBagConstraints.NONE; n.anchor = GridBagConstraints.WEST;
        n.insets = new Insets(0, 8, 0, 0);
        norte.add(avancadoBtn, n);
        n.gridy = 4; n.fill = GridBagConstraints.HORIZONTAL; n.insets = new Insets(0, 0, 0, 0);
        norte.add(avancado, n);
        n.gridy = 5; n.weighty = 1;
        norte.add(Box.createGlue(), n);


        JPanel sul = new JPanel(new BorderLayout(6, 0));
        sul.setBorder(BorderFactory.createEmptyBorder(8, 10, 10, 10));
        sul.setOpaque(false);
        JLabel rotCmd = new JLabel("Comando");
        rotCmd.setForeground(COR_SUAVE);
        sul.add(rotCmd, BorderLayout.WEST);
        sul.add(comandoField, BorderLayout.CENTER);

        abas.addTab("Servidor", semBorda(new JScrollPane(norte)));
        abas.addTab("Jogadores", semBorda(new JScrollPane(montarAbaJogadores())));
        abas.addTab("Desempenho", semBorda(new JScrollPane(montarAbaDesempenho())));
        abas.addTab("Mods", semBorda(new JScrollPane(montarAbaMods())));
        abas.addTab("Regras", semBorda(new JScrollPane(montarAbaMapa())));
        abas.addTab("Loadouts", semBorda(new JScrollPane(montarAbaSalvar())));
        JPanel painelConsole = new JPanel(new BorderLayout());
        painelConsole.add(new JScrollPane(console), BorderLayout.CENTER);
        painelConsole.add(sul, BorderLayout.SOUTH);
        JSplitPane divisor = new JSplitPane(JSplitPane.VERTICAL_SPLIT, abas, painelConsole);
        divisor.setResizeWeight(0.75);
        divisor.setDividerLocation(500);
        setLayout(new BorderLayout());
        add(divisor, BorderLayout.CENTER);

        detectarBtn.addActionListener(e -> detectar(true));
        iniciarBtn.addActionListener(e -> iniciar());
        pararBtn.addActionListener(e -> parar());
        comandoField.addActionListener(e -> enviarComando());
        tipoBox.addActionListener(e -> atualizarTipo());
        modsBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(pastaModsPadrao());
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                modsField.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });
        modsField.setText(pastaModsPadrao());
        pastaField.setText(pastaBase.getAbsolutePath());
        pastaBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(pastaBase);
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                pastaField.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });
        javaBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle("Escolha o java.exe (ou java) do Java exigido");
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                javaField.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });
        diagBtn.addActionListener(e -> {
            final int porta = servidor != null && portaAberta > 0 ? portaAberta : (Integer) portaSpin.getValue();
            new Thread(() -> diagnosticar(porta), "diagnostico").start();
        });
        abrirPastaBtn.addActionListener(e -> {
            File alvo = new File(pastaField.getText().trim());
            try {
                alvo.mkdirs();
                Desktop.getDesktop().open(alvo);
            } catch (Exception ex) {
                log("Não consegui abrir a pasta " + alvo + ": " + ex.getMessage());
            }
        });
        diagBtn.setEnabled(false);
        diagBtn.setToolTipText("Ligue o servidor para testar a conexão");
        Component edVersao = versaoBox.getEditor().getEditorComponent();
        if (edVersao instanceof javax.swing.text.JTextComponent) {
            ((javax.swing.text.JTextComponent) edVersao).getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    SwingUtilities.invokeLater(MineServer.this::atualizarCompatibilidade);
                }

                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    SwingUtilities.invokeLater(MineServer.this::atualizarCompatibilidade);
                }

                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                }
            });
        }
        versaoBox.addActionListener(e -> atualizarCompatibilidade());
        tipoBox.setSelectedIndex(1);
        Runtime.getRuntime().addShutdownHook(new Thread(this::pararTunel));
        carregarConfig();
        atualizarTipo();
        atualizarPerfis(null);
        listarMundos();

        montarVisual(divisor, painelConsole);
        setSize(1060, 940);
        setLocationRelativeTo(null);

        log("Servidores ficam em: " + pastaBase.getAbsolutePath());
        carregarManifesto();
    }

    private static JTextField campo() {
        JTextField f = new JTextField();
        f.setEditable(false);
        f.setFont(new Font(Font.MONOSPACED, Font.BOLD, 14));
        return f;
    }

    private static void addLinha(JPanel p, int linha, String rotulo, JTextField f) {
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 6, 3, 6);
        c.gridy = linha;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0;
        p.add(new JLabel(rotulo), c);
        c.gridx = 1; c.weightx = 1;
        p.add(f, c);
        JButton copiar = new JButton("Copiar");
        copiar.addActionListener(e -> {
            String t = f.getText().replace("   porta ", ":").trim().split("\\s+")[0];
            if (!t.isBlank() && t.contains(":")) {
                Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(t), null);
                copiar.setText("Copiado!");
                javax.swing.Timer volta = new javax.swing.Timer(1400, ev -> copiar.setText("Copiar"));
                volta.setRepeats(false);
                volta.start();
            }
        });
        c.gridx = 2; c.weightx = 0;
        p.add(copiar, c);
    }

    private void log(String s) {
        if (AUTOTESTE != null) System.out.println(s);
        SwingUtilities.invokeLater(() -> {
            try {
                javax.swing.text.StyledDocument d = console.getStyledDocument();
                d.insertString(d.getLength(), s + "\n", estiloLinha(s));
                if (console.getDocument().getLength() > 200_000) {
                    console.getDocument().remove(0, 50_000);
                }
            } catch (Exception ignored) {
            }
            console.setCaretPosition(console.getDocument().getLength());
        });
    }

    private void definirStatus(String s) {
        SwingUtilities.invokeLater(() -> {
            statusLabel.setText(s);
            statusLabel.setToolTipText(s);
            pilula.setEstado(estadoDe(s));
        });
    }

    private void setRodando(boolean rodando) {
        iniciarBtn.setEnabled(!rodando);
        pararBtn.setEnabled(rodando);
        versaoBox.setEnabled(!rodando);
        portaSpin.setEnabled(!rodando);
        ramSpin.setEnabled(!rodando);
        detectarBtn.setEnabled(!rodando);
        tipoBox.setEnabled(!rodando);
        tunelChk.setEnabled(!rodando);
        perfilCarregarBtn.setEnabled(!rodando);
        perfilIniciarBtn.setEnabled(!rodando);
        backupRestaurarBtn.setEnabled(!rodando);
        pastaField.setEnabled(!rodando);
        pastaBtn.setEnabled(!rodando);
        javaField.setEnabled(!rodando);
        javaBtn.setEnabled(!rodando);
        diagBtn.setEnabled(rodando);
        diagBtn.setToolTipText(rodando ? "Testa se dá para entrar no servidor de fora" : "Ligue o servidor para testar a conexão");
        if (rodando) {
            avisoTipoLbl.setVisible(false);
            bedrockUsarBtn.setVisible(false);
            forgeField.setEnabled(false);
            modsField.setEnabled(false);
            modsBtn.setEnabled(false);
            pularClienteChk.setEnabled(false);
            bedrockChk.setEnabled(false);
        } else {
            atualizarTipo();
        }
    }

    private void atualizarTipo() {
        boolean forge = tipo() != 0;
        String nc = NOMES_CARREGADOR[tipo()];
        carregadorLbl.setText(tipo() == 3 ? "Versão do Fabric Loader:" : "Versão do " + (forge ? nc : "Forge") + ":");
        forgeField.setToolTipText(tipo() == 2 ? "Ex.: 21.1.77. Deixe em branco para usar a versão mais nova do NeoForge."
                : tipo() == 3 ? "Ex.: 0.16.10. Deixe em branco para usar a versão estável mais nova do Fabric Loader."
                : "Ex.: 47.2.0. Deixe em branco para usar a versão recomendada do Forge.");
        forgeField.setEnabled(forge);
        modsField.setEnabled(forge);
        modsBtn.setEnabled(forge);
        pularClienteChk.setEnabled(forge);
        atualizarBedrockUi();
        atualizarCompatibilidade();
    }

    private static final File CONFIG = new File(System.getProperty("user.home"), ".servidor-minecraft.properties");
    private volatile String versaoSalva = "";

    /** Lembra as últimas escolhas para não voltarem ao padrão quando o app for reaberto. */
    private void carregarConfig() {
        Properties p = new Properties();
        try (Reader r = new InputStreamReader(new FileInputStream(CONFIG), StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException e) {
            return;
        }
        aplicarConfig(p);
        String la = p.getProperty("loadout.ativo", "");
        if (!la.isBlank() && arquivoLoadout(la).isFile()) {
            loadoutAtivo = la;
            loadoutChip.setText("Loadout: " + la);
        }
        String ultimo = p.getProperty("ultimoDir", "");
        if (!ultimo.isBlank() && new File(ultimo).isDirectory()) dirAtual = new File(ultimo);
    }

    private static void defina(JTextField f, String valor, String padrao) {
        f.setText(valor == null || valor.isBlank() ? padrao : valor);
    }

    private static int inteiro(String s, int padrao) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return padrao;
        }
    }

    private static void indice(JComboBox<String> box, String s, int padrao) {
        int i = inteiro(s == null ? "" : s, padrao);
        box.setSelectedIndex(i >= 0 && i < box.getItemCount() ? i : padrao);
    }

    /** Coloca na tela tudo o que está guardado (última sessão ou um perfil salvo). */
    private void aplicarConfig(Properties p) {
        tipoBox.setSelectedIndex("vanilla".equals(p.getProperty("tipo")) ? 0 : indiceTipo(p.getProperty("tipo")));
        forgeField.setText(p.getProperty("forge", ""));
        defina(modsField, p.getProperty("mods"), pastaModsPadrao());
        defina(pastaField, p.getProperty("pasta"), pastaBase.getAbsolutePath());
        javaField.setText(p.getProperty("java", ""));
        pirataChk.setSelected(!"false".equals(p.getProperty("pirata", "true")));
        bedrockChk.setSelected("true".equals(p.getProperty("bedrock")));
        tunelChk.setSelected("true".equals(p.getProperty("tunel")));
        portaSpin.setValue(inteiro(p.getProperty("porta", ""), PORTA_PADRAO));
        ramSpin.setValue(inteiro(p.getProperty("ram", ""), ramSugerida()));
        String v = p.getProperty("versao", "");
        versaoSalva = v;
        if (!v.isBlank()) versaoBox.setSelectedItem(v);

        String fonte = p.getProperty("mapa.fonte", "manter");
        (fonte.equals("meu") ? mapaMeuRb : fonte.equals("novo") ? mapaNovoRb : mapaManterRb).setSelected(true);
        mapaCaminhoField.setText(p.getProperty("mapa.caminho", ""));
        soConfigChk.setSelected("true".equals(p.getProperty("mapa.soconfig", "false")));
        defina(mundoNomeField, p.getProperty("mapa.nome"), "world");
        seedField.setText(p.getProperty("mapa.seed", ""));
        indice(tipoMundoBox, p.getProperty("mapa.tipo"), 0);
        indice(modoJogoBox, p.getProperty("mapa.modo"), 0);
        indice(dificuldadeBox, p.getProperty("mapa.dificuldade"), 2);
        maxJogSpin.setValue(inteiro(p.getProperty("mapa.max", ""), 10));
        defina(motdField, p.getProperty("mapa.motd"), "Meu servidor Minecraft");
        pvpChk.setSelected(!"false".equals(p.getProperty("mapa.pvp")));
        aplicarRegrasChk.setSelected(!"false".equals(p.getProperty("mapa.aplicar")));
        backupEncerrarChk.setSelected(!"false".equals(p.getProperty("backup.encerrar")));
        int bmin = inteiro(p.getProperty("backup.min", ""), 30);
        backupAgendadoChk.setSelected(p.getProperty("backup.agendado") != null
                ? "true".equals(p.getProperty("backup.agendado")) : bmin > 0);
        backupMinSpin.setValue(Math.max(5, bmin <= 0 ? 30 : bmin));
        backupPularChk.setSelected(!"false".equals(p.getProperty("backup.pular")));
        backupManterSpin.setValue(inteiro(p.getProperty("backup.manter", ""), 5));
        atualizarTipo();
    }

    private Properties coletarConfig() {
        Properties p = new Properties();
        p.setProperty("tipo", TIPOS[tipo()]);
        p.setProperty("versao", String.valueOf(versaoBox.getEditor().getItem()).trim());
        p.setProperty("forge", forgeField.getText().trim());
        p.setProperty("mods", modsField.getText().trim());
        p.setProperty("pasta", pastaField.getText().trim());
        p.setProperty("java", javaField.getText().trim());
        p.setProperty("pirata", String.valueOf(pirataChk.isSelected()));
        p.setProperty("bedrock", String.valueOf(bedrockChk.isSelected()));
        p.setProperty("tunel", String.valueOf(tunelChk.isSelected()));
        p.setProperty("porta", String.valueOf(portaSpin.getValue()));
        p.setProperty("ram", String.valueOf(ramSpin.getValue()));
        p.setProperty("mapa.fonte", mapaMeuRb.isSelected() ? "meu" : mapaNovoRb.isSelected() ? "novo" : "manter");
        p.setProperty("mapa.caminho", mapaCaminhoField.getText().trim());
        p.setProperty("mapa.soconfig", String.valueOf(soConfigChk.isSelected()));
        p.setProperty("mapa.nome", mundoNomeField.getText().trim());
        p.setProperty("mapa.seed", seedField.getText().trim());
        p.setProperty("mapa.tipo", String.valueOf(tipoMundoBox.getSelectedIndex()));
        p.setProperty("mapa.modo", String.valueOf(modoJogoBox.getSelectedIndex()));
        p.setProperty("mapa.dificuldade", String.valueOf(dificuldadeBox.getSelectedIndex()));
        p.setProperty("mapa.max", String.valueOf(maxJogSpin.getValue()));
        p.setProperty("mapa.motd", motdField.getText());
        p.setProperty("mapa.pvp", String.valueOf(pvpChk.isSelected()));
        p.setProperty("mapa.aplicar", String.valueOf(aplicarRegrasChk.isSelected()));
        p.setProperty("backup.encerrar", String.valueOf(backupEncerrarChk.isSelected()));
        p.setProperty("backup.min", String.valueOf(backupMinSpin.getValue()));
        p.setProperty("backup.agendado", String.valueOf(backupAgendadoChk.isSelected()));
        p.setProperty("backup.pular", String.valueOf(backupPularChk.isSelected()));
        p.setProperty("backup.manter", String.valueOf(backupManterSpin.getValue()));
        return p;
    }

    private void salvarConfig() {
        Properties p = coletarConfig();
        File ultimo = dirAtual;
        if (ultimo != null) p.setProperty("ultimoDir", ultimo.getAbsolutePath());
        if (loadoutAtivo != null) p.setProperty("loadout.ativo", loadoutAtivo);
        try (Writer w = new OutputStreamWriter(new FileOutputStream(CONFIG), StandardCharsets.UTF_8)) {
            p.store(w, "Servidor Minecraft Rapido");
        } catch (IOException ignored) {
        }
    }

    private static String pastaModsPadrao() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home");
        if (os.contains("win")) {
            String appdata = System.getenv("APPDATA");
            return Paths.get(appdata != null ? appdata : home, ".minecraft", "mods").toString();
        }
        if (os.contains("mac")) {
            return Paths.get(home, "Library", "Application Support", "minecraft", "mods").toString();
        }
        return Paths.get(home, ".minecraft", "mods").toString();
    }

    // ------------------------------------------------- Lista de versões

    private void carregarManifesto() {
        new Thread(() -> {
            try {
                String json = baixarTexto(MANIFESTO);
                Matcher m = Pattern.compile(
                        "\"id\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"type\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"url\"\\s*:\\s*\"([^\"]+)\"")
                        .matcher(json);
                List<String> releases = new ArrayList<>();
                synchronized (versoes) {
                    while (m.find()) {
                        versoes.put(m.group(1), m.group(3));
                        if (m.group(2).equals("release")) releases.add(m.group(1));
                    }
                }
                SwingUtilities.invokeLater(() -> {
                    for (String v : releases) versaoBox.addItem(v);
                    if (versaoSalva != null && !versaoSalva.isBlank()) versaoBox.setSelectedItem(versaoSalva);
                    log("Lista de versões carregada (" + releases.size() + " versões oficiais).");
                    detectar(false);
                });
            } catch (Exception e) {
                log("Não foi possível carregar a lista de versões da Mojang: " + e.getMessage());
                log("Digite a versão manualmente (ex.: 1.21.4) e verifique sua internet.");
            }
        }).start();
    }

    // ----------------------------------------- Detectar Minecraft aberto

    static class Deteccao {
        String versao;
        String bruto;
        boolean modificado;
        String forge;
        /** "forge", "neoforge" ou "fabric" (null = sem carregador conhecido). */
        String loader;
        String gameDir;
        long pid;
        String java;
        String instancia;
        int mods = -1;
        String memoria;
        long inicioMs;
        boolean parcial;
        boolean ehMinecraft;
        boolean peloLog;
        long logMs;
        String memoriaUso;
        ProcessoAberto processo;
    }

    /** Lê a linha de comando de um processo Java e diz se é um Minecraft (e qual). */
    private Deteccao analisarProcesso(long pid, String exe, String cmd) {
        Pattern pArg = Pattern.compile("--version\\s+\"?([^\\s\"]+)\"?");
        Pattern pPasta = Pattern.compile("versions[\\\\/]([^\\\\/\\s\"]+)[\\\\/]");
        Pattern pVer = Pattern.compile("(?<![\\d.])1\\.\\d{1,2}(?:\\.\\d{1,2})?(?![\\d.])");
        String baixo = cmd.toLowerCase(Locale.ROOT);
        if (!(baixo.contains("net.minecraft") || baixo.contains("--gamedir")
                || baixo.contains("--assetsdir") || baixo.contains("minecraft"))) return null;
            String bruto = null;
            Matcher m = pArg.matcher(cmd);
            if (m.find()) {
                bruto = m.group(1);
            } else {
                Matcher mp = pPasta.matcher(cmd);
                if (mp.find()) bruto = mp.group(1);
            }
            if (bruto == null) return null;

            String versao = null;
            synchronized (versoes) {
                if (versoes.containsKey(bruto)) {
                    versao = bruto;
                } else {
                    Matcher mv = pVer.matcher(bruto);
                    while (mv.find()) {
                        if (versoes.isEmpty() || versoes.containsKey(mv.group())) {
                            versao = mv.group();
                            break;
                        }
                    }
                }
            }
            if (versao == null) versao = bruto;

            // Forge: argumentos --fml.* (1.13+) ou nome do perfil (1.20.1-forge-47.2.0 etc.)
            String forge = null;
            String mcForge = null;
            Matcher mf = Pattern.compile("--fml\\.forgeVersion\\s+\"?(\\d+(?:\\.\\d+)+)\"?").matcher(cmd);
            if (mf.find()) forge = mf.group(1);
            Matcher mm = Pattern.compile("--fml\\.mcVersion\\s+\"?(\\d+\\.\\d+(?:\\.\\d+)?)\"?").matcher(cmd);
            if (mm.find()) mcForge = mm.group(1);
            Matcher mb = Pattern.compile("(1\\.\\d+(?:\\.\\d+)?)-forge-?(?:\\1-)?(\\d+(?:\\.\\d+)+)").matcher(bruto);
            if (mb.find()) {
                if (forge == null) forge = mb.group(2);
                if (mcForge == null) mcForge = mb.group(1);
            }
            String loader = forge != null ? "forge" : null;
            Matcher mn = Pattern.compile("--fml\\.neoForgeVersion\\s+\"?(\\d+(?:\\.\\d+)+(?:-beta)?)\"?").matcher(cmd);
            if (mn.find()) {
                forge = mn.group(1);
                loader = "neoforge";
            }
            if (loader == null) {
                Matcher mfa = Pattern.compile("fabric-loader[-/\\\\](\\d+\\.\\d+\\.\\d+)").matcher(cmd);
                if (mfa.find()) {
                    forge = mfa.group(1);
                    loader = "fabric";
                    String mcFab = grupo(bruto, "fabric-loader-[0-9.]+-(\\S+)");
                    if (mcFab != null) mcForge = mcFab;
                }
            }
            if (forge != null && mcForge != null) versao = mcForge;

            String gameDir = null;
            Matcher mg = Pattern.compile("--gameDir\\s+(\"[^\"]+\"|\\S+)").matcher(cmd);
            if (mg.find()) gameDir = mg.group(1).replace("\"", "");

            Deteccao d = new Deteccao();
            d.versao = versao;
            d.bruto = bruto;
            d.forge = forge;
            d.loader = loader;
            d.gameDir = gameDir;
            d.modificado = forge == null && !versao.equals(bruto);
            completarDeteccao(d, pid, exe, cmd);
            return d;
    }

    private void completarDeteccao(Deteccao d, long pid, String exe, String cmd) {
        d.pid = pid;
        if (d.gameDir == null) {
            File padrao = new File(ehWindows() ? System.getenv().getOrDefault("APPDATA", "")
                    : System.getProperty("user.home"), ".minecraft");
            if (padrao.isDirectory()) d.gameDir = padrao.getAbsolutePath();
        }
        if (d.gameDir != null) {
            File gd = new File(d.gameDir);
            d.instancia = gd.getName().equalsIgnoreCase(".minecraft") || gd.getName().equalsIgnoreCase("minecraft")
                    ? (gd.getParentFile() != null && gd.getParentFile().getParentFile() != null
                    && gd.getParentFile().getParentFile().getName().equalsIgnoreCase("instances")
                    ? gd.getParentFile().getName() : "Minecraft") : gd.getName();
            File[] jars = new File(gd, "mods").listFiles((x, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
            if (jars != null) d.mods = jars.length;
        } else {
            d.instancia = "Minecraft";
        }
        if (exe != null && !exe.isBlank()) {
            File f = new File(exe);
            File semW = new File(f.getParentFile(), f.getName().replaceFirst("(?i)^javaw", "java"));
            d.java = (semW.isFile() ? semW : f).getAbsolutePath();
        }
        Matcher mx = Pattern.compile("-Xmx(\\d+)([kKmMgG])").matcher(cmd);
        if (mx.find()) d.memoria = mx.group(1) + mx.group(2).toUpperCase(Locale.ROOT) + "B";
        ProcessHandle.of(pid).flatMap(h -> h.info().startInstant())
                .ifPresent(t -> d.inicioMs = t.toEpochMilli());
    }

    /** Um programa aberto no PC. */
    static class ProcessoAberto {
        long pid;
        String nome;
        String exe;
        String titulo;
        String cmd;
        String descricao;
        long memoria;
    }

    private volatile String erroListagem;
    private volatile String fonteListagem = "";

    /** Todos os programas abertos. No Windows pergunta ao próprio sistema (inclui o título da janela). */
    private List<ProcessoAberto> listarProcessos() {
        List<ProcessoAberto> r0;
        try {
            r0 = ehWindows() ? processosWindows() : new ArrayList<>();
        } catch (Throwable t) {
            erroListagem = "Falha ao ler a lista do PowerShell (" + t + "). Usando o tasklist.";
            r0 = ehWindows() ? processosTasklist() : new ArrayList<>();
        }
        final List<ProcessoAberto> r = r0;
        if (!r.isEmpty()) return r;
        fonteListagem = "Java";
        long meuPid = ProcessHandle.current().pid();
        ProcessHandle.allProcesses().forEach(ph -> {
            if (ph.pid() == meuPid) return;
            ProcessHandle.Info info = ph.info();
            ProcessoAberto p = new ProcessoAberto();
            p.pid = ph.pid();
            p.exe = info.command().orElse(null);
            p.nome = p.exe != null ? new File(p.exe).getName() : "pid " + p.pid;
            p.cmd = info.commandLine().orElse(null);
            if (p.cmd == null) {
                String[] args = info.arguments().orElse(null);
                if (args != null) p.cmd = (p.exe != null ? p.exe : "") + " " + String.join(" ", args);
            }
            r.add(p);
        });
        return r;
    }

    private List<ProcessoAberto> processosWindows() {
        List<ProcessoAberto> r = new ArrayList<>();
        long meuPid = ProcessHandle.current().pid();
        String script = "[Console]::OutputEncoding = [Text.Encoding]::UTF8\n"
                + "$t = @{}; $d = @{}\n"
                + "Get-Process | ForEach-Object { if ($_.MainWindowTitle) { $t[[int]$_.Id] = $_.MainWindowTitle }; "
                + "if ($_.ProcessName -like 'java*') { try { $d[[int]$_.Id] = $_.Description } catch {} } }\n"
                + "Get-CimInstance Win32_Process | ForEach-Object { [pscustomobject]@{ Id = [int]$_.ProcessId; "
                + "Nome = $_.Name; Exe = $_.ExecutablePath; Titulo = $t[[int]$_.ProcessId]; Cmd = $_.CommandLine; "
                + "Mem = [long]$_.WorkingSetSize; Desc = $d[[int]$_.ProcessId] } } "
                + "| ConvertTo-Json -Compress\n";
        try {
            String b64 = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
            long[] pidPs = {-1};
            String json = rodarComTimeout(Arrays.asList("powershell", "-NoProfile", "-NonInteractive",
                    "-ExecutionPolicy", "Bypass", "-EncodedCommand", b64), 12, StandardCharsets.UTF_8, pidPs);
            if (json == null) {
                erroListagem = "O Windows demorou demais para responder (PowerShell). Usando a lista simples de programas.";
                return processosTasklist();
            }
            for (Map<String, Object> o : lerJsonObjetos(json)) {
                try {
                    ProcessoAberto pa = new ProcessoAberto();
                    pa.pid = Long.parseLong(String.valueOf(o.get("Id")));
                    if (pa.pid == meuPid || pa.pid == pidPs[0]) continue;
                    pa.nome = (String) o.get("Nome");
                    pa.exe = (String) o.get("Exe");
                    pa.titulo = (String) o.get("Titulo");
                    pa.cmd = (String) o.get("Cmd");
                    pa.descricao = (String) o.get("Desc");
                    Object mem = o.get("Mem");
                    if (mem != null) pa.memoria = Long.parseLong(String.valueOf(mem));
                    if (pa.nome == null) pa.nome = "pid " + pa.pid;
                    r.add(pa);
                } catch (Exception ignored) {
                }
            }
            if (r.isEmpty()) {
                erroListagem = "O PowerShell não devolveu a lista de programas: "
                        + json.substring(0, Math.min(300, json.length())).trim();
                return processosTasklist();
            }
            erroListagem = null;
            fonteListagem = "PowerShell";
        } catch (Exception e) {
            erroListagem = "Não consegui pedir a lista de programas ao PowerShell: " + e.getMessage();
            return processosTasklist();
        }
        return r;
    }

    /** Plano B no Windows: "tasklist /v" (nome, PID e título da janela) + o que o Java consegue ver. */
    private List<ProcessoAberto> processosTasklist() {
        List<ProcessoAberto> r = new ArrayList<>();
        Map<Long, String> titulos = new HashMap<>();
        Map<Long, String> nomes = new HashMap<>();
        Map<Long, Long> mems = new HashMap<>();
        String csv = rodarComTimeout(Arrays.asList("tasklist", "/v", "/fo", "csv", "/nh"), 25,
                charsetConsole(),
                null);
        if (csv != null) {
            Pattern campo = Pattern.compile("\"((?:[^\"]|\"\")*)\"");
            for (String linha : csv.split("\\r?\\n")) {
                Matcher m = campo.matcher(linha);
                List<String> c = new ArrayList<>();
                while (m.find()) c.add(m.group(1).replace("\"\"", "\""));
                if (c.size() < 9) continue;
                try {
                    long pid = Long.parseLong(c.get(1).trim());
                    nomes.put(pid, c.get(0));
                    String mem = c.get(4).replaceAll("[^0-9]", "");
                    if (!mem.isEmpty()) mems.put(pid, Long.parseLong(mem) * 1024);
                    String t = c.get(c.size() - 1).trim();
                    if (!t.isEmpty() && !t.equalsIgnoreCase("N/A") && !t.equalsIgnoreCase("N/D")) titulos.put(pid, t);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        long meuPid = ProcessHandle.current().pid();
        ProcessHandle.allProcesses().forEach(ph -> {
            if (ph.pid() == meuPid) return;
            ProcessHandle.Info info = ph.info();
            ProcessoAberto p = new ProcessoAberto();
            p.pid = ph.pid();
            p.exe = info.command().orElse(null);
            p.nome = nomes.getOrDefault(p.pid, p.exe != null ? new File(p.exe).getName() : "pid " + p.pid);
            p.titulo = titulos.get(p.pid);
            p.memoria = mems.getOrDefault(p.pid, 0L);
            p.cmd = info.commandLine().orElse(null);
            r.add(p);
        });
        fonteListagem = csv != null ? "tasklist" : "Java";
        Set<Long> vistos = new HashSet<>();
        for (ProcessoAberto p : r) vistos.add(p.pid);
        for (Map.Entry<Long, String> e : nomes.entrySet()) {
            if (vistos.contains(e.getKey()) || e.getKey() == meuPid) continue;
            ProcessoAberto p = new ProcessoAberto();
            p.pid = e.getKey();
            p.nome = e.getValue();
            p.titulo = titulos.get(e.getKey());
            p.memoria = mems.getOrDefault(e.getKey(), 0L);
            r.add(p);
        }
        if (csv == null && erroListagem != null) erroListagem += " O tasklist também não respondeu.";
        return r;
    }

    private static Charset charsetConsole() {
        try {
            return Charset.forName("Cp850");
        } catch (Exception e) {
            return StandardCharsets.ISO_8859_1;
        }
    }

    /** Roda um comando do sistema e devolve a saída; null se demorar mais que o limite (o processo é encerrado). */
    static String rodarComTimeout(List<String> comando, int segundos, java.nio.charset.Charset cs, long[] pidOut) {
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(comando).redirectErrorStream(true);
            p = pb.start();
            p.getOutputStream().close(); // sem isso o PowerShell fica esperando entrada e nunca termina
            if (pidOut != null) pidOut[0] = p.pid();
            final Process proc = p;
            final ByteArrayOutputStream buf = new ByteArrayOutputStream();
            Thread leitor = new Thread(() -> {
                try (InputStream in = proc.getInputStream()) {
                    in.transferTo(buf);
                } catch (IOException ignored) {
                }
            }, "ler-saida");
            leitor.setDaemon(true);
            leitor.start();
            if (!p.waitFor(segundos, TimeUnit.SECONDS)) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                return null;
            }
            leitor.join(3000);
            synchronized (buf) {
                return new String(buf.toByteArray(), cs);
            }
        } catch (Exception e) {
            if (p != null) p.destroyForcibly();
            return null;
        }
    }

    private static final Pattern P_TITULO_MC = Pattern.compile("(?i)^minecraft\\*?\\s*(?:forge\\s*)?(1\\.\\d+(?:\\.\\d+)?)?");

    /** Transforma um programa aberto em "Minecraft detectado", se for um. */
    private Deteccao deteccaoDe(ProcessoAberto p) {
        Deteccao d = null;
        if (p.cmd != null && p.cmd.toLowerCase(Locale.ROOT).contains("java")
                || p.nome != null && p.nome.toLowerCase(Locale.ROOT).startsWith("java")) {
            if (p.cmd != null) {
                try {
                    d = analisarProcesso(p.pid, p.exe, p.cmd);
                } catch (Exception ignored) {
                }
            }
        }
        if (d == null && p.titulo != null && p.nome != null && p.nome.toLowerCase(Locale.ROOT).startsWith("java")) {
            // Sem linha de comando (ex.: jogo aberto como administrador): usa o título da janela.
            Matcher m = P_TITULO_MC.matcher(p.titulo.trim());
            if (m.find()) {
                d = new Deteccao();
                d.versao = m.group(1) != null ? m.group(1) : "";
                d.bruto = d.versao;
                d.parcial = true;
                d.pid = p.pid;
                d.instancia = p.titulo.trim();
                if (p.exe != null) {
                    File f = new File(p.exe);
                    File semW = new File(f.getParentFile(), f.getName().replaceFirst("(?i)^javaw", "java"));
                    d.java = (semW.isFile() ? semW : f).getAbsolutePath();
                }
            }
        }
        if (d != null) {
            d.processo = p;
            d.ehMinecraft = true;
        }
        return d;
    }

    /** Todos os Minecraft abertos agora (e programas Java que podem ser ele). */
    private List<Deteccao> detectarTodos() {
        return combinar(listarProcessos(), false);
    }

    /** Todos os programas abertos; Minecraft e Java primeiro. */
    private List<Deteccao> listarTodosProgramas() {
        return combinar(listarProcessos(), true);
    }

    // ---- detecção pelo log do jogo (funciona mesmo quando o Windows esconde os detalhes do processo)

    static boolean ehJava(ProcessoAberto p) {
        String n = p.nome == null ? "" : p.nome.toLowerCase(Locale.ROOT);
        String d = p.descricao == null ? "" : p.descricao.toLowerCase(Locale.ROOT);
        String e = p.exe == null ? "" : p.exe.toLowerCase(Locale.ROOT);
        return n.startsWith("java") || d.contains("openjdk") || d.contains("java") || e.endsWith("javaw.exe")
                || e.endsWith("java.exe") || e.endsWith("/java");
    }

    static String formatarMem(long bytes) {
        if (bytes <= 0) return null;
        double gb = bytes / 1024.0 / 1024 / 1024;
        return gb >= 1 ? String.format("%.1f GB", gb) : (bytes / 1024 / 1024) + " MB";
    }

    /** Pastas de jogo dos launchers mais comuns (Minecraft Launcher, TLauncher, CurseForge, Prism, MultiMC...). */
    private List<File> pastasDeJogoConhecidas() {
        List<File> r = new ArrayList<>();
        String home = System.getProperty("user.home");
        String appdata = System.getenv().getOrDefault("APPDATA", home);
        String local = System.getenv().getOrDefault("LOCALAPPDATA", home);
        r.add(new File(appdata, ".minecraft"));
        r.add(new File(home, ".minecraft"));
        File[] raizesInstancias = {
                new File(home, "curseforge/minecraft/Instances"),
                new File(home, "Documents/Curse/Minecraft/Instances"),
                new File(appdata, "PrismLauncher/instances"), new File(appdata, "MultiMC/instances"),
                new File(appdata, "ATLauncher/instances"), new File(appdata, "com.modrinth.theseus/profiles"),
                new File(appdata, "ModrinthApp/profiles"), new File(appdata, "gdlauncher_next/instances"),
                new File(local, "PrismLauncher/instances"), new File(appdata, ".technic/modpacks"),
                new File(appdata, ".feather"), new File(appdata, ".tlauncher/legacy/Minecraft/game")};
        for (File raiz : raizesInstancias) {
            File[] filhos = raiz.listFiles(File::isDirectory);
            if (filhos == null) continue;
            for (File f : filhos) {
                r.add(f);
                r.add(new File(f, ".minecraft"));
                r.add(new File(f, "minecraft"));
            }
        }
        // a pasta de mods que já está no app também vale
        String mods = modsField.getText().trim();
        if (!mods.isEmpty() && new File(mods).getParentFile() != null) r.add(new File(mods).getParentFile());
        String gd = gameDirDetectado;
        if (gd != null) r.add(new File(gd));
        return r;
    }

    /** Jogos que parecem abertos agora: logs/latest.log recente e sem a linha de encerramento. */
    private List<Deteccao> detectarPorLogs() {
        List<Deteccao> res = new ArrayList<>();
        Set<String> vistos = new HashSet<>();
        long agora = System.currentTimeMillis();
        for (File gd : pastasDeJogoConhecidas()) {
            File log = new File(gd, "logs/latest.log");
            if (!log.isFile()) continue;
            String chave;
            try {
                chave = gd.getCanonicalPath().toLowerCase(Locale.ROOT);
            } catch (IOException e) {
                chave = gd.getAbsolutePath().toLowerCase(Locale.ROOT);
            }
            if (!vistos.add(chave)) continue;
            if (agora - log.lastModified() > 12L * 3600 * 1000) continue;
            try {
                String fim = lerFim(log, 6000);
                if (fim.contains("Stopping!") || fim.contains("Stopping worker threads")) continue;
                String inicio = lerInicio(log, 400_000);
                Deteccao d = analisarLog(inicio);
                if (d == null) continue;
                if (d.gameDir == null) d.gameDir = gd.getAbsolutePath();
                File g = new File(d.gameDir);
                String nome = g.getName();
                if (nome.equalsIgnoreCase(".minecraft") || nome.equalsIgnoreCase("minecraft")) {
                    File pai = g.getParentFile();
                    nome = pai != null && pai.getParentFile() != null
                            && pai.getParentFile().getName().toLowerCase(Locale.ROOT).matches("instances|profiles")
                            ? pai.getName() : "Minecraft";
                }
                d.instancia = nome;
                File[] jars = new File(g, "mods").listFiles((x, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
                if (jars != null) d.mods = jars.length;
                d.peloLog = true;
                d.ehMinecraft = true;
                d.inicioMs = 0;
                d.logMs = log.lastModified();
                res.add(d);
            } catch (Exception ignored) {
            }
        }
        res.sort((a, b) -> Long.compare(b.logMs, a.logMs));
        return res;
    }

    /** Lê versão, Forge e pasta do jogo das primeiras linhas do latest.log. */
    private static Deteccao analisarLog(String txt) {
        String ver = grupo(txt, "--version, ([^,\\]\\s]+)");
        String gd = grupo(txt, "--gameDir, ([^,\\]]+)");
        String forge = grupo(txt, "--fml\\.forgeVersion, ([0-9][0-9.]*)");
        String mcf = grupo(txt, "--fml\\.mcVersion, ([0-9]+\\.[0-9.]+)");
        String neo = grupo(txt, "--fml\\.neoForgeVersion, ([0-9][0-9.]*)");
        String fabric = txt.contains("net.fabricmc") || txt.contains("Loading Minecraft") && txt.contains("Fabric Loader")
                ? "fabric" : null;
        if (mcf == null) mcf = grupo(txt, "Loading Minecraft ([0-9]+\\.[0-9.]+) with Fabric");
        String fabV = grupo(txt, "with Fabric Loader ([0-9]+\\.[0-9.]*[0-9])");
        if (mcf == null) mcf = grupo(txt, "Minecraft Version:? (1\\.[0-9.]+)");
        if (mcf == null && ver != null) mcf = grupo(ver, "(1\\.\\d+(?:\\.\\d+)?)");
        if (forge == null && ver != null) forge = grupo(ver, "forge-?(?:1\\.[0-9.]+-)?([0-9]+\\.[0-9.]+)");
        if (mcf == null && forge == null) return null;
        Deteccao d = new Deteccao();
        d.versao = mcf != null ? mcf : "";
        d.bruto = ver != null ? ver : d.versao;
        d.forge = neo != null ? neo : forge != null ? forge : fabV;
        d.loader = neo != null ? "neoforge" : forge != null ? "forge" : fabV != null ? "fabric" : null;
        d.modificado = d.loader == null && fabric != null;
        d.gameDir = gd != null ? gd.trim() : null;
        return d;
    }

    private static String lerFim(File f, int bytes) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long ini = Math.max(0, raf.length() - bytes);
            raf.seek(ini);
            byte[] b = new byte[(int) (raf.length() - ini)];
            raf.readFully(b);
            return new String(b, StandardCharsets.ISO_8859_1);
        }
    }

    private static String lerInicio(File f, int bytes) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            return new String(in.readNBytes(bytes), StandardCharsets.UTF_8);
        }
    }

    /** Junta o que o processo e os logs dizem. Programas Java sem detalhes aparecem como candidatos. */
    private List<Deteccao> combinar(List<ProcessoAberto> procs, boolean todosProgramas) {
        List<Deteccao> mc = new ArrayList<>();
        List<ProcessoAberto> javaSemInfo = new ArrayList<>();
        List<Deteccao> outros = new ArrayList<>();
        Set<String> vistosOutros = new HashSet<>();
        for (ProcessoAberto p : procs) {
            Deteccao d;
            try {
                d = deteccaoDe(p);
            } catch (Throwable t) {
                d = null;
            }
            if (d != null && !d.parcial) {
                if (d.memoriaUso == null) d.memoriaUso = formatarMem(p.memoria);
                mc.add(d);
            } else if (ehJava(p)) {
                javaSemInfo.add(p);
            } else if (todosProgramas) {
                boolean temJanela = p.titulo != null && !p.titulo.isBlank();
                if (ehWindows() && !temJanela) continue;
                if (!ehWindows() && p.cmd == null) continue;
                if (!vistosOutros.add(p.nome + "|" + p.titulo)) continue;
                Deteccao o = new Deteccao();
                o.processo = p;
                o.pid = p.pid;
                o.instancia = temJanela ? p.titulo : p.nome;
                outros.add(o);
            }
        }
        javaSemInfo.sort((a, b) -> Long.compare(b.memoria, a.memoria));
        Set<String> dirs = new HashSet<>();
        for (Deteccao d : mc) if (d.gameDir != null) dirs.add(new File(d.gameDir).getAbsolutePath().toLowerCase(Locale.ROOT));
        // jogos achados pelo log: ganham o processo Java sem detalhes que usa mais memória
        List<Deteccao> porLog;
        try {
            porLog = detectarPorLogs();
        } catch (Throwable t) {
            porLog = new ArrayList<>();
            erroListagem = "Não consegui ler os logs do jogo: " + t;
        }
        for (Deteccao d : porLog) {
            if (dirs.contains(new File(d.gameDir).getAbsolutePath().toLowerCase(Locale.ROOT))) continue;
            if (!javaSemInfo.isEmpty()) {
                ProcessoAberto p = javaSemInfo.remove(0);
                d.processo = p;
                d.pid = p.pid;
                d.memoriaUso = formatarMem(p.memoria);
                if (p.exe != null) {
                    File f = new File(p.exe);
                    File semW = new File(f.getParentFile(), f.getName().replaceFirst("(?i)^javaw", "java"));
                    d.java = (semW.isFile() ? semW : f).getAbsolutePath();
                }
            } else if (procs.stream().noneMatch(MineServer::ehJava)) {
                continue; // nenhum Java aberto: o log é de um jogo que fechou sem gravar o fim
            }
            mc.add(d);
        }
        // Java que sobrou (sem detalhes e sem log): candidatos, o que usa mais memória primeiro
        for (ProcessoAberto p : javaSemInfo) {
            Deteccao d;
            try {
                d = deteccaoDe(p); // pode ter sido achado pelo título da janela
            } catch (Throwable t) {
                d = null;
            }
            if (d == null) {
                d = new Deteccao();
                d.processo = p;
                d.pid = p.pid;
                d.instancia = p.titulo != null && !p.titulo.isBlank() ? p.titulo
                        : p.descricao != null && !p.descricao.isBlank() ? p.descricao : p.nome;
            }
            d.memoriaUso = formatarMem(p.memoria);
            if (todosProgramas || p.memoria <= 0 || p.memoria > 300L * 1024 * 1024 || d.ehMinecraft) mc.add(d);
        }
        outros.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.instancia, b.instancia));
        mc.addAll(outros);
        return mc;
    }

    /** Lê o JSON do PowerShell (lista de objetos simples) sem regex, para aguentar linhas de comando enormes. */
    static List<Map<String, Object>> lerJsonObjetos(String s) {
        List<Map<String, Object>> res = new ArrayList<>();
        int i = 0, n = s.length();
        Map<String, Object> atual = null;
        String chave = null;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '{') {
                atual = new HashMap<>();
                chave = null;
                i++;
            } else if (c == '}') {
                if (atual != null) res.add(atual);
                atual = null;
                i++;
            } else if (c == '"') {
                StringBuilder sb = new StringBuilder();
                i++;
                while (i < n) {
                    char d = s.charAt(i);
                    if (d == '\\' && i + 1 < n) {
                        char e = s.charAt(i + 1);
                        if (e == 'u' && i + 5 < n) {
                            try {
                                sb.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16));
                            } catch (NumberFormatException ex) {
                                sb.append('?');
                            }
                            i += 6;
                            continue;
                        }
                        sb.append(e == 'n' ? '\n' : e == 't' ? '\t' : e == 'r' ? '\r' : e == 'b' || e == 'f' ? ' ' : e);
                        i += 2;
                        continue;
                    }
                    if (d == '"') break;
                    sb.append(d);
                    i++;
                }
                i++;
                if (atual != null) {
                    if (chave == null) {
                        chave = sb.toString();
                    } else {
                        atual.put(chave, sb.toString());
                        chave = null;
                    }
                }
            } else if (c == '-' || Character.isDigit(c) || Character.isLetter(c)) {
                int ini = i;
                while (i < n && ",}] \t\r\n".indexOf(s.charAt(i)) < 0) i++;
                String v = s.substring(ini, i);
                if (atual != null && chave != null) {
                    atual.put(chave, v.equals("null") ? null : v);
                    chave = null;
                }
            } else {
                i++;
            }
        }
        return res;
    }


    private volatile boolean escolhaFeita;

    /** Detecção silenciosa (ao carregar a lista de versões) ou o seletor de instâncias (botão). */
    private void detectar(boolean mostrarDialogo) {
        if (mostrarDialogo) {
            abrirSeletor(false);
            return;
        }
        if (escolhaFeita || seletorAberto != null) return;
        new Thread(() -> {
            List<Deteccao> ds;
            try {
                ds = detectarTodos();
            } catch (Exception e) {
                log("Erro ao procurar o Minecraft: " + e.getMessage());
                return;
            }
            if (ds.size() == 1) SwingUtilities.invokeLater(() -> {
                if (!escolhaFeita && seletorAberto == null) aplicarDeteccao(ds.get(0));
            });
        }, "detectar").start();
    }

    /** Preenche versão, Forge, pasta de mods, mapas e Java a partir do Minecraft escolhido. */
    private void aplicarDeteccao(Deteccao res) {
        String gd = acharPastaDoJogo(res);
        if (gd != null) {
            res.gameDir = gd;
            File mods = new File(gd, "mods");
            modsField.setText(mods.getAbsolutePath());
            gameDirDetectado = gd;
            listarMundos();
        }
        if (res.parcial) {
            if (!res.versao.isEmpty()) versaoBox.setSelectedItem(res.versao);
            if (res.java != null) javaField.setText(res.java);
            log("Minecraft escolhido pelo título da janela: " + res.instancia + ". Detalhes do carregador de mods indisponíveis.");
            logPastaMods(gd);
            return;
        }
        if (res.versao != null && !res.versao.isEmpty()) versaoBox.setSelectedItem(res.versao);
        if (res.java != null && new File(res.java).isFile()) {
            javaField.setText(res.java);
        }
        if (res.forge != null) {
            String lo = res.loader != null ? res.loader : "forge";
            tipoBox.setSelectedIndex(indiceTipo(lo));
            forgeField.setText(res.forge);
            log("Minecraft escolhido: " + res.instancia + " — " + res.versao + " com " + rotuloCarregador(res) + ".");
        } else {
            log("Minecraft escolhido: " + res.instancia + " — versão " + res.versao
                    + (res.modificado ? " (perfil: " + res.bruto + ")" : "") + ".");
            if (res.modificado) {
                log("Aviso: o perfil do seu jogo usa um carregador que o app não conhece (Quilt ou outro). "
                        + "Este app monta servidor Vanilla, Forge, NeoForge ou Fabric.");
            } else if (gd == null || contarMods(new File(gd, "mods")) <= 0) {
                tipoBox.setSelectedIndex(0);
            } else {
                tipoBox.setSelectedIndex(1); // tem mods: provavelmente Forge mesmo sem a versão aparecer
            }
        }
        logPastaMods(gd);
        if (res.java != null) log("Java do servidor: o mesmo do jogo (" + res.java + ").");
    }

    static String rotuloCarregador(Deteccao d) {
        if (d.forge == null) return null;
        String lo = d.loader != null ? d.loader : "forge";
        return NOMES_CARREGADOR[indiceTipo(lo)] + " " + d.forge;
    }

    private void logPastaMods(String gd) {
        if (gd == null) {
            log("Não achei a pasta de mods desse jogo. Escolha em \"Pasta de mods\" na aba Servidor.");
            return;
        }
        int n = contarMods(new File(gd, "mods"));
        log("Pasta de mods: " + new File(gd, "mods").getAbsolutePath()
                + (n >= 0 ? " (" + n + " mods)" : " (ainda não existe)") + ".");
    }

    private static int contarMods(File dir) {
        File[] jars = dir.listFiles((x, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
        return jars == null ? -1 : jars.length;
    }

    /**
     * Pasta do jogo (a que tem "mods"): a da linha de comando; senão, a do jogo aberto achado pelo log
     * (mesma versão de preferência); senão, a pasta de launcher com a pasta mods mexida mais recentemente.
     */
    private String acharPastaDoJogo(Deteccao d) {
        if (d.gameDir != null && new File(d.gameDir).isDirectory()) return new File(d.gameDir).getAbsolutePath();
        try {
            List<Deteccao> logs = detectarPorLogs();
            for (Deteccao l : logs) {
                if (l.gameDir != null && d.versao != null && d.versao.equals(l.versao)
                        && new File(l.gameDir).isDirectory()) return l.gameDir;
            }
            for (Deteccao l : logs) if (l.gameDir != null && new File(l.gameDir).isDirectory()) return l.gameDir;
        } catch (Throwable ignored) {
        }
        File melhor = null;
        long quando = 0;
        try {
            for (File gd : pastasDeJogoConhecidas()) {
                File mods = new File(gd, "mods");
                if (!mods.isDirectory()) continue;
                long t = Math.max(mods.lastModified(), new File(gd, "logs/latest.log").lastModified());
                if (t > quando) {
                    quando = t;
                    melhor = gd;
                }
            }
        } catch (Throwable ignored) {
        }
        return melhor != null ? melhor.getAbsolutePath() : d.gameDir;
    }

    // ------------------------------------------------ Iniciar o servidor

    private void iniciar() {
        if (servidor != null) return;
        final String versao = String.valueOf(versaoBox.getEditor().getItem()).trim();
        if (versao.isEmpty() || versao.equals("null")) {
            JOptionPane.showMessageDialog(this, "Escolha ou digite a versão do Minecraft.");
            return;
        }
        final int porta = (Integer) portaSpin.getValue();
        final int ram = (Integer) ramSpin.getValue();
        final int tipoServ = tipo();
        final boolean usarForge = tipoServ != 0;
        final String forgeVer = forgeField.getText().trim();
        final String modsDir = modsField.getText().trim();
        final boolean pular = pularClienteChk.isSelected();
        String pastaTexto = pastaField.getText().trim();
        if (!pastaTexto.isEmpty()) pastaBase = new File(pastaTexto);
        javaManual = javaField.getText().trim().replace("\"", "");
        bedrockAtivo = tipoServ != 1 && bedrockChk.isSelected();
        if (bedrockAtivo && tipoServ == 0 && !versaoAceitaBedrock(versao)) {
            JOptionPane.showMessageDialog(this, "Para liberar Bedrock, o Minecraft precisa ser 1.20.5 ou mais novo\n"
                    + "(é a partir dela que o Geyser funciona). Mude a versão ou desmarque \"Liberar Bedrock\".",
                    "Bedrock", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        final OpcoesMundo mundo = lerMundo();
        if (mundo == null) return;
        salvarConfig();
        salvarLoadoutAtivo();
        setRodando(true);
        definirStatus("Preparando...");
        new Thread(() -> {
            try {
                executar(versao, porta, ram, tipoServ, forgeVer, modsDir, pular, mundo);
            } catch (Exception e) {
                final boolean cancelado = e instanceof Cancelado;
                log(cancelado ? "Início cancelado." : "ERRO: " + e.getMessage());
                SwingUtilities.invokeLater(() -> {
                    servidor = null;
                    setRodando(false);
                    definirStatus(cancelado ? "Parado" : "Parado (erro)");
                    if (!cancelado) {
                        JOptionPane.showMessageDialog(this, e.getMessage(), "Erro", JOptionPane.ERROR_MESSAGE);
                    }
                });
            }
        }).start();
    }

    private void executar(String versao, int portaPedida, int ram, int tipoServ,
                          String forgeInformado, String modsDir, boolean pularCliente,
                          OpcoesMundo mundo) throws Exception {
        final File dir;
        final List<String> alvo; // argumentos do java depois da memória
        final String javaBin;
        final boolean usarForge = tipoServ != 0;
        tipoServAtual = tipoServ;
        versaoServAtual = versao;
        xmxAtual = ram;
        if (usarForge) {
            String forgeVer = forgeInformado.isEmpty() ? descobrirCarregador(tipoServ, versao) : forgeInformado;
            dir = new File(pastaBase, versao + "-" + TIPOS[tipoServ] + "-" + forgeVer);
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("Não consegui criar a pasta " + dir);
            log("Pasta do servidor: " + dir.getAbsolutePath());
            javaBin = resolverJava(javaExigido(versao), tipoServ != 3);
            log("Java usado: " + javaBin);
            alvo = tipoServ == 1 ? prepararForge(dir, versao, forgeVer, javaBin)
                    : tipoServ == 2 ? prepararNeoForge(dir, forgeVer, javaBin)
                    : prepararFabric(dir, versao, forgeVer);
            if (!bedrockAtivo) removerModsDoApp(dir);
            copiarMods(dir, modsDir, pularCliente);
            copiarConfigsDoPack(dir, modsDir);
            if (bedrockAtivo) instalarGeyserMod(dir, tipoServ, versao);
            prepararSkins(dir, tipoServ, versao, pirataChk.isSelected());
        } else {
            dir = new File(pastaBase, bedrockAtivo ? versao + "-paper" : versao);
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("Não consegui criar a pasta " + dir);
            log("Pasta do servidor: " + dir.getAbsolutePath());
            if (bedrockAtivo) {
                File jar = prepararPaper(dir, versao);
                instalarGeyser(dir);
                alvo = List.of("-jar", jar.getName(), "--nogui");
                javaBin = resolverJava(Math.max(21, javaExigido(versao)), false);
                log("Java usado: " + javaBin);
            } else {
                File jar = prepararJar(dir, versao);
                alvo = List.of("-jar", jar.getName());
                javaBin = resolverJava(javaExigido(versao), false);
                log("Java usado: " + javaBin);
            }
        }
        aceitarEula(dir);
        dirAtual = dir;
        modsComErro.clear();
        synchronized (ultimasLinhas) {
            ultimasLinhas.clear();
        }
        modIdsComDependencia.clear();
        jarsCulpados.clear();
        aplicarMundo(dir, versao, mundo);
        if (usarForge) copiarClonesParaMundo(dir, modsDir);
        SwingUtilities.invokeLater(this::salvarConfig);

        int porta = portaPedida;
        int tentativas = 0;
        while (!portaLivre(porta) && tentativas < 50) {
            porta++;
            tentativas++;
        }
        if (!portaLivre(porta)) throw new IOException("Nenhuma porta livre a partir de " + portaPedida + ".");
        if (porta != portaPedida) {
            final int pUsada = porta;
            log("A porta " + portaPedida + " está ocupada; usando a " + porta + ".");
            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this,
                    "A porta " + portaPedida + " já está em uso por outro programa.\n"
                            + "Este servidor vai usar a porta " + pUsada + ".\n\n"
                            + "No Minecraft, conecte usando a porta " + pUsada + " (veja os endereços na janela).",
                    "Porta alterada", JOptionPane.WARNING_MESSAGE));
        }
        configurarPorta(dir, porta);
        otimizarProps(dir, usarForge);

        List<String> cmd = new ArrayList<>();
        cmd.add(javaBin);
        cmd.add("-Xms" + Math.min(ram, ram >= 6144 ? 3072 : 1024) + "M");
        cmd.add("-Xmx" + ram + "M");
        cmd.addAll(flagsDesempenho(ram));
        if (usarForge && ram < 6144) {
            log("AVISO: " + ram + " MB de RAM é pouco para um modpack grande. Com pouca memória o servidor "
                    + "engasga, chunks não carregam e ele pode travar. Recomendado: " + ramSugerida()
                    + " MB ou mais (campo RAM). RAM total do PC: " + ramTotalMb() + " MB.");
        }
        cmd.addAll(alvo);
        cmd.add("nogui");
        ProcessBuilder pb = new ProcessBuilder(cmd);
        log("Pasta de execução: " + dir.getAbsolutePath());
        log("Comando: " + String.join(" ", cmd));
        pb.directory(dir);
        pb.redirectErrorStream(true);

        log("Iniciando o servidor " + versao + "...");
        final Process p = pb.start();
        servidor = p;
        inicioMs = System.currentTimeMillis();
        final int portaFinal = porta;
        mostrarEnderecos(portaFinal);
        definirStatus("Iniciando servidor " + versao + "... aguarde (o primeiro start demora mais)");

        Thread leitor = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String linha;
                while ((linha = r.readLine()) != null) {
                    final String l = linha;
                    if (!capturarHelp(l) && !capturarMonitor(l) && !capturarLista(l)) log(l);
                    guardarLinha(l);
                    verificarAtraso(l);
                    analisarLinha(l);
                    Matcher me = P_ERRO.matcher(l);
                    if (me.find()) modsComErro.add(me.group(1).trim());
                    Matcher md = P_DEP.matcher(l);
                    if (md.find()) modIdsComDependencia.add(md.group(2));
                    Matcher mx = P_MIXIN.matcher(l);
                    if (mx.find()) modIdsComDependencia.add(mx.group(1));
                    Matcher mf = P_FRAME_CLIENTE.matcher(l);
                    if (mf.find()) jarsCulpados.add(mf.group(1));
                    verificarFalhaDeCarga(p, l, dir);
                    java.util.concurrent.CountDownLatch espera = salvouLatch;
                    if (espera != null && l.contains("Saved the game")) espera.countDown();
                    if (l.contains("Done (")) {
                        definirStatus("ONLINE — conecte em localhost:" + portaFinal
                                + " (ou use o IP da rede local / internet abaixo)");
                        SwingUtilities.invokeLater(this::iniciarTimerBackup);
                        iniciarTunel(portaFinal);
                        new Thread(() -> diagnosticar(portaFinal), "diagnostico").start();
                    }
                }
            } catch (IOException ignored) {
            }
            int codigo = -1;
            try {
                codigo = p.waitFor();
            } catch (InterruptedException ignored) {
            }
            final int cod = codigo;
            SwingUtilities.invokeLater(() -> servidorEncerrado(cod));
        });
        leitor.setDaemon(true);
        leitor.start();
    }

    // ------------------------------------------------ Forge

    private static final String FORGE_PROMOS =
            "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json";
    private static final String FORGE_MAVEN = "https://maven.minecraftforge.net/net/minecraftforge/forge/";

    /** Retorna a versão recomendada (ou a mais recente) do Forge para a versão do Minecraft. */
    private String descobrirForge(String mc) throws Exception {
        log("Procurando a versão do Forge para o Minecraft " + mc + "...");
        String json = baixarTexto(FORGE_PROMOS);
        String q = Pattern.quote(mc);
        String v = grupo(json, "\"" + q + "-recommended\"\\s*:\\s*\"([^\"]+)\"");
        if (v == null) v = grupo(json, "\"" + q + "-latest\"\\s*:\\s*\"([^\"]+)\"");
        if (v == null) throw new IOException("Não encontrei Forge para o Minecraft " + mc
                + ". Digite a versão do Forge manualmente.");
        log("Forge escolhido: " + v);
        return v;
    }

    /** Versão do Java que a Mojang usa para esta versão do Minecraft (8, 16, 17, 21...). */
    private int javaExigido(String mc) throws Exception {
        String urlVersao;
        synchronized (versoes) {
            urlVersao = versoes.get(mc);
        }
        if (urlVersao == null) return Runtime.version().feature();
        Matcher jm = Pattern.compile("\"javaVersion\"\\s*:\\s*\\{[^}]*\"majorVersion\"\\s*:\\s*(\\d+)")
                .matcher(baixarTexto(urlVersao));
        return jm.find() ? Integer.parseInt(jm.group(1)) : 8;
    }

    private static boolean ehWindows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
    }

    /**
     * Escolhe o java.exe do servidor. Forge só funciona com a versão EXATA do Java do Minecraft
     * (ex.: 1.18.2 = Java 17; Java 21 ou 26 quebra). Procura nas pastas comuns, incluindo o
     * Java que o launcher do Minecraft instala.
     */
    private String resolverJava(int exigido, boolean exato) throws IOException {
        String manual = javaManual;
        if (manual != null && !manual.isBlank()) {
            File f = new File(manual);
            if (!f.isFile()) throw new IOException("O Java escolhido não existe: " + manual);
            return f.getAbsolutePath();
        }
        String proprio = Paths.get(System.getProperty("java.home"), "bin",
                ehWindows() ? "java.exe" : "java").toString();
        int atual = Runtime.version().feature();
        if (atual == exigido || (!exato && atual >= exigido)) return proprio;

        log("Este app está no Java " + atual + ", mas o servidor precisa do Java " + exigido
                + (exato ? " (exatamente)" : " ou superior") + ". Procurando um Java " + exigido + "...");
        for (File h : acharJavas()) {
            if (majorDe(h) == exigido) {
                File bin = new File(new File(h, "bin"), ehWindows() ? "java.exe" : "java");
                if (bin.isFile()) return bin.getAbsolutePath();
            }
        }
        File baixado = baixarJava(exigido);
        if (baixado != null) return baixado.getAbsolutePath();
        throw new IOException("Não encontrei o Java " + exigido + " neste computador e não consegui baixar.\n"
                + "Instale o Java " + exigido + " (ex.: Eclipse Temurin, https://adoptium.net) e tente de novo,\n"
                + "ou escolha o java.exe dele no campo \"Java do servidor\".");
    }

    private static int majorDe(File home) {
        try {
            for (String l : Files.readAllLines(new File(home, "release").toPath())) {
                if (l.startsWith("JAVA_VERSION=")) {
                    String v = l.substring("JAVA_VERSION=".length()).replace("\"", "").trim();
                    if (v.startsWith("1.")) v = v.substring(2);
                    Matcher m = Pattern.compile("^(\\d+)").matcher(v);
                    if (m.find()) return Integer.parseInt(m.group(1));
                }
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    private static List<File> acharJavas() {
        List<Path> raizes = new ArrayList<>();
        String home = System.getProperty("user.home");
        String[] envs = {"ProgramFiles", "ProgramFiles(x86)", "ProgramW6432"};
        String[] subs = {"Java", "Eclipse Adoptium", "Microsoft", "Zulu", "Amazon Corretto", "BellSoft",
                "Semeru", "AdoptOpenJDK", "Android\\Android Studio\\jbr"};
        for (String e : envs) {
            String pf = System.getenv(e);
            if (pf == null) continue;
            for (String s : subs) raizes.add(Paths.get(pf, s));
        }
        String appdata = System.getenv("APPDATA");
        String local = System.getenv("LOCALAPPDATA");
        if (appdata != null) raizes.add(Paths.get(appdata, ".minecraft", "runtime"));
        if (local != null) {
            raizes.add(Paths.get(local, "Packages", "Microsoft.4297127D64EC6_8wekyb3d8bbwe",
                    "LocalCache", "Local", "runtime"));
        }
        raizes.add(Paths.get(home, ".minecraft", "runtime"));
        raizes.add(Paths.get(home, "Library", "Application Support", "minecraft", "runtime"));
        raizes.add(Paths.get(home, ".jdks"));
        raizes.add(PASTA_JAVAS.toPath());
        raizes.add(Paths.get("/usr/lib/jvm"));
        raizes.add(Paths.get("/Library/Java/JavaVirtualMachines"));
        String jh = System.getenv("JAVA_HOME");
        if (jh != null) raizes.add(Paths.get(jh));

        String nomeJava = ehWindows() ? "java.exe" : "java";
        List<File> homes = new ArrayList<>();
        for (Path r : raizes) {
            if (!Files.isDirectory(r)) continue;
            try (java.util.stream.Stream<Path> s = Files.walk(r, 7)) {
                s.filter(p -> p.getFileName() != null && p.getFileName().toString().equals(nomeJava)
                                && p.getParent() != null && p.getParent().getFileName() != null
                                && p.getParent().getFileName().toString().equals("bin")
                                && Files.isRegularFile(p))
                        .forEach(p -> homes.add(p.getParent().getParent().toFile()));
            } catch (Exception ignored) {
            }
        }
        return homes;
    }

    /** Instala o servidor Forge (se preciso) e devolve os argumentos para iniciá-lo. */
    private List<String> prepararForge(File dir, String mc, String forgeVer, String javaBin) throws Exception {
        String id = mc + "-" + forgeVer;
        String nome = "forge-" + id + "-installer.jar";
        return prepararInstalador(dir, "Forge", id, FORGE_MAVEN + id + "/" + nome, nome,
                "libraries/net/minecraftforge/forge/" + id + "/", javaBin);
    }

    private List<String> prepararNeoForge(File dir, String ver, String javaBin) throws Exception {
        String nome = "neoforge-" + ver + "-installer.jar";
        return prepararInstalador(dir, "NeoForge", ver, NEO_MAVEN + ver + "/" + nome, nome,
                "libraries/net/neoforged/neoforge/" + ver + "/", javaBin);
    }

    /** Baixa o instalador (Forge/NeoForge), roda --installServer e devolve os argumentos para iniciar. */
    private List<String> prepararInstalador(File dir, String rotulo, String id, String url, String nome,
                                            String relLibs, String javaBin) throws Exception {
        String argName = ehWindows() ? "win_args.txt" : "unix_args.txt";
        List<String> pronto = localizarInstalado(dir, relLibs + argName, rotulo);
        if (pronto != null) {
            log("Servidor " + rotulo + " " + id + " já instalado.");
            return pronto;
        }
        File instalador = new File(dir, nome);
        File tmp = new File(dir, nome + ".part");
        log("Baixando o instalador do " + rotulo + " " + id + "...");
        HttpResponse<Path> r = http.send(
                HttpRequest.newBuilder(URI.create(url)).header("User-Agent", UA).build(),
                HttpResponse.BodyHandlers.ofFile(tmp.toPath()));
        if (r.statusCode() != 200) {
            tmp.delete();
            throw new IOException("Não consegui baixar o " + rotulo + " " + id + " (HTTP " + r.statusCode()
                    + "). Confira a versão do " + rotulo + "."
                    + (rotulo.equals("Forge") ? " Versões muito antigas (1.7/1.8) não são suportadas." : ""));
        }
        try {
            String esperado = baixarTexto(url + ".sha1").trim();
            if (!esperado.isEmpty() && !sha1(tmp).equalsIgnoreCase(esperado.split("\\s+")[0])) {
                tmp.delete();
                throw new IOException("O instalador do " + rotulo + " está corrompido (SHA-1 não confere). Tente de novo.");
            }
        } catch (IOException e) {
            if (e.getMessage() != null && e.getMessage().contains("corrompido")) throw e;
            log("Aviso: não consegui verificar o SHA-1 do instalador do " + rotulo + ".");
        }
        Files.move(tmp.toPath(), instalador.toPath(), StandardCopyOption.REPLACE_EXISTING);

        log("Instalando o servidor " + rotulo + " (baixa bibliotecas, pode demorar alguns minutos)...");
        definirStatus("Instalando o " + rotulo + "... aguarde");
        ProcessBuilder pb = new ProcessBuilder(javaBin, "-jar", instalador.getName(), "--installServer");
        pb.directory(dir);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        p.getOutputStream().close();
        String pref = "[" + rotulo.toLowerCase(Locale.ROOT) + "] ";
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String l;
            while ((l = br.readLine()) != null) log(pref + l);
        }
        int codigo = p.waitFor();
        pronto = localizarInstalado(dir, relLibs + argName, rotulo);
        if (codigo != 0 || pronto == null) {
            throw new IOException("A instalação do " + rotulo + " falhou (código " + codigo
                    + "). Veja o console para detalhes.");
        }
        log(rotulo + " instalado.");
        return pronto;
    }

    private static List<String> localizarInstalado(File dir, String relArgs, String rotulo) {
        if (new File(dir, relArgs).exists()) return List.of("@" + relArgs);
        if (!rotulo.equals("Forge")) return null;
        File[] jars = dir.listFiles((d, n) -> n.startsWith("forge-") && n.endsWith(".jar")
                && !n.contains("installer"));
        if (jars != null && jars.length > 0) return List.of("-jar", jars[0].getName());
        return null;
    }

    // ------------------------------------------------ NeoForge e Fabric

    private static final String NEO_MAVEN = "https://maven.neoforged.net/releases/net/neoforged/neoforge/";

    private String descobrirCarregador(int t, String mc) throws Exception {
        if (t == 1) return descobrirForge(mc);
        if (t == 2) return descobrirNeoForge(mc);
        return descobrirFabric(mc);
    }

    /** NeoForge numera pela versão do Minecraft: 1.21.1 -> 21.1.x ; 26.1 -> 26.1.0.x */
    static String prefixoNeoForge(String mc) {
        int[] n = numeros(mc);
        if (n.length == 0) return null;
        if (n[0] == 1) return n[1] + "." + n[2] + ".";
        return n[0] + "." + n[1] + "." + n[2] + ".";
    }

    static int compararVersoes(String a, String b) {
        String[] x = a.split("[.-]"), y = b.split("[.-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            String p = i < x.length ? x[i] : "0", q = i < y.length ? y[i] : "0";
            boolean np = p.matches("\\d+"), nq = q.matches("\\d+");
            int c = np && nq ? Long.compare(Long.parseLong(p), Long.parseLong(q))
                    : np ? 1 : nq ? -1 : p.compareTo(q);
            if (c != 0) return c;
        }
        return 0;
    }

    /** Escolhe a versão do NeoForge para o Minecraft (a estável mais nova; se não houver, a beta mais nova). */
    @SuppressWarnings("unchecked")
    static String escolherNeoForge(Object json, String mc) {
        String pre = prefixoNeoForge(mc);
        Object vs = caminhoJson(json, "versions");
        if (pre == null || !(vs instanceof List)) return null;
        String estavel = null, qualquer = null;
        for (Object o : (List<Object>) vs) {
            String v = String.valueOf(o);
            if (!v.startsWith(pre)) continue;
            if (qualquer == null || compararVersoes(v, qualquer) > 0) qualquer = v;
            if (!v.contains("beta") && !v.contains("alpha") && (estavel == null || compararVersoes(v, estavel) > 0))
                estavel = v;
        }
        return estavel != null ? estavel : qualquer;
    }

    private String descobrirNeoForge(String mc) throws Exception {
        log("Procurando a versão do NeoForge para o Minecraft " + mc + "...");
        String v = escolherNeoForge(lerJson(baixarTextoUa(
                "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge")), mc);
        if (v == null) throw new IOException("Não encontrei NeoForge para o Minecraft " + mc + "."
                + (mc.equals("1.20.1") ? "\nPara 1.20.1, escolha o tipo Forge (o NeoForge começou na 1.20.2)." : "")
                + "\nConfira a versão ou digite a versão do NeoForge manualmente.");
        log("NeoForge escolhido: " + v);
        return v;
    }

    @SuppressWarnings("unchecked")
    static String escolherFabric(Object json) {
        if (!(json instanceof List) || ((List<Object>) json).isEmpty()) return null;
        for (Object o : (List<Object>) json) {
            if ("true".equals(String.valueOf(caminhoJson(o, "loader", "stable"))))
                return String.valueOf(caminhoJson(o, "loader", "version"));
        }
        Object v = caminhoJson(((List<Object>) json).get(0), "loader", "version");
        return v == null ? null : String.valueOf(v);
    }

    private String descobrirFabric(String mc) throws Exception {
        log("Procurando a versão do Fabric Loader para o Minecraft " + mc + "...");
        String v = escolherFabric(lerJson(baixarTextoUa("https://meta.fabricmc.net/v2/versions/loader/" + mc)));
        if (v == null) throw new IOException("O Fabric não tem suporte para o Minecraft " + mc + ".");
        log("Fabric Loader escolhido: " + v);
        return v;
    }

    /** Baixa o "server launcher" do Fabric (ele mesmo baixa o Minecraft e as bibliotecas no 1º start). */
    @SuppressWarnings("unchecked")
    private List<String> prepararFabric(File dir, String mc, String loader) throws Exception {
        File jar = new File(dir, "fabric-server-mc." + mc + "-loader." + loader + ".jar");
        if (jar.isFile() && jar.length() > 0) {
            log("Servidor Fabric " + mc + " (loader " + loader + ") já instalado.");
            return List.of("-jar", jar.getName());
        }
        String inst = null;
        Object lista = lerJson(baixarTextoUa("https://meta.fabricmc.net/v2/versions/installer"));
        if (lista instanceof List) {
            for (Object o : (List<Object>) lista) {
                if (inst == null || "true".equals(String.valueOf(caminhoJson(o, "stable")))) {
                    inst = String.valueOf(caminhoJson(o, "version"));
                    if ("true".equals(String.valueOf(caminhoJson(o, "stable")))) break;
                }
            }
        }
        if (inst == null) throw new IOException("Não consegui consultar o instalador do Fabric.");
        log("Baixando o servidor Fabric " + mc + " (loader " + loader + ")...");
        definirStatus("Instalando o Fabric... aguarde");
        try {
            baixarArquivo("https://meta.fabricmc.net/v2/versions/loader/" + mc + "/" + loader + "/" + inst
                    + "/server/jar", jar);
        } catch (Exception e) {
            throw new IOException("Não consegui baixar o Fabric " + loader + " para o Minecraft " + mc + " ("
                    + e.getMessage() + "). Confira a versão do Fabric Loader.");
        }
        log("Fabric pronto (no primeiro start ele baixa o Minecraft e as bibliotecas).");
        return List.of("-jar", jar.getName());
    }

    /** Mod Fabric que se declara "só cliente" no fabric.mod.json. */
    private static boolean soClienteFabric(File jar) {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar)) {
            ZipEntry e = z.getEntry("fabric.mod.json");
            if (e == null) return false;
            return Pattern.compile("\"environment\"\\s*:\\s*\"client\"").matcher(lerTexto(z, e)).find();
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Mods que o próprio app colocou no servidor (Geyser etc.): não são apagados ao sincronizar a pasta mods. */
    private static Set<String> modsDoApp(File dir) {
        Set<String> s = listaMods(dir, "mods-do-app.txt");
        s.addAll(listaMods(dir, "mods-skin.txt"));
        return s;
    }

    private static Set<String> listaMods(File dir, String arquivo) {
        Set<String> s = new LinkedHashSet<>();
        try {
            Path p = dir.toPath().resolve(arquivo);
            if (Files.exists(p)) {
                for (String l : Files.readAllLines(p, StandardCharsets.UTF_8)) if (!l.isBlank()) s.add(l.trim());
            }
        } catch (IOException ignored) {
        }
        return s;
    }

    private void removerModsDoApp(File dir) {
        Set<String> s = listaMods(dir, "mods-do-app.txt");
        if (s.isEmpty()) return;
        for (String n : s) new File(dir, "mods/" + n).delete();
        new File(dir, "mods-do-app.txt").delete();
        log("Bedrock desligado: Geyser e Floodgate removidos deste servidor.");
    }

    /**
     * Com online-mode=false o servidor não pega as skins da Mojang e todo mundo vira Steve/Alex.
     * O SkinRestorer (só no servidor, ninguém precisa instalar) busca a skin pelo nome e manda para todos.
     * Nunca impede o servidor de abrir.
     */
    private void prepararSkins(File dir, int tipoServ, String mc, boolean pirata) {
        File mods = new File(dir, "mods");
        Set<String> antigos = listaMods(dir, "mods-skin.txt");
        Path lista = dir.toPath().resolve("mods-skin.txt");
        try {
            if (!pirata) {
                for (String a : antigos) new File(mods, a).delete();
                Files.deleteIfExists(lista);
                return;
            }
            File[] jars = mods.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
            if (jars != null) {
                for (File j : jars) {
                    String n = j.getName().toLowerCase(Locale.ROOT);
                    if (!antigos.contains(j.getName()) && (n.startsWith("skinrestorer") || n.startsWith("skinsrestorer"))) {
                        log("Skins: seu modpack já tem um mod de skins (" + j.getName() + ").");
                        return;
                    }
                }
            }
            if (!jarsDoMod(mods, "skinrestorer").stream().allMatch(antigos::contains)) {
                log("Skins: seu modpack já tem o SkinRestorer.");
                return;
            }
            String loader = tipoServ == 1 ? "forge" : tipoServ == 2 ? "neoforge" : "fabric";
            if (tipoServ == 3 && jarsDoMod(mods, "fabric-api").isEmpty()) {
                log("Skins: para mostrar as skins no Fabric, coloque o Fabric API nos seus mods.");
                return;
            }
            String[] arq = arquivoModrinth(lerJson(baixarTextoUa(urlModrinth("skinrestorer", loader, mc))));
            if (arq == null) {
                log("Skins: o mod SkinRestorer não existe para " + TIPOS[tipoServ] + " " + mc
                        + ". Quem usa Minecraft não original vai aparecer com skin padrão.");
                return;
            }
            File f = new File(mods, arq[1]);
            if (!f.isFile()) {
                log("Skins: baixando o SkinRestorer (" + arq[1] + ") para as skins aparecerem no modo não original...");
                baixarArquivo(arq[0], f);
                if (arq[2] != null && !sha1(f).equalsIgnoreCase(arq[2])) {
                    f.delete();
                    log("Skins: o download veio corrompido; tento de novo na próxima vez.");
                    return;
                }
            }
            for (String a : antigos) if (!a.equals(arq[1])) new File(mods, a).delete();
            Files.writeString(lista, arq[1]);
            log("Skins: SkinRestorer ativo. Cada jogador aparece com a skin da conta original que tem o mesmo nome. "
                    + "Para trocar, o jogador digita no chat: /skin set mojang <nome> (ou /skin set web classic <link da imagem>).");
        } catch (Exception e) {
            boolean temVelho = false;
            for (String a : antigos) if (new File(mods, a).isFile()) temVelho = true;
            log("Skins: não consegui consultar o SkinRestorer (" + e.getMessage() + ")"
                    + (temVelho ? "; usando o que já está instalado." : ". O servidor abre mesmo assim."));
        }
    }

    private static String urlModrinth(String slug, String loader, String mc) {
        return "https://api.modrinth.com/v2/project/" + slug + "/version?loaders=%5B%22" + loader + "%22%5D"
                + (mc == null ? "" : "&game_versions=%5B%22" + mc + "%22%5D");
    }

    /** Arquivo principal da versão mais nova de uma lista do Modrinth: {url, nome, sha1}. */
    @SuppressWarnings("unchecked")
    static String[] arquivoModrinth(Object vs) {
        if (!(vs instanceof List) || ((List<Object>) vs).isEmpty()) return null;
        Object escolhida = ((List<Object>) vs).get(0); // o Modrinth lista da mais nova para a mais antiga
        Object files = caminhoJson(escolhida, "files");
        if (!(files instanceof List)) return null;
        Object melhor = null;
        for (Object f : (List<Object>) files) {
            if (melhor == null || "true".equals(String.valueOf(caminhoJson(f, "primary")))) melhor = f;
        }
        if (melhor == null) return null;
        Object sha = caminhoJson(melhor, "hashes", "sha1");
        return new String[]{String.valueOf(caminhoJson(melhor, "url")), String.valueOf(caminhoJson(melhor, "filename")),
                sha == null ? null : String.valueOf(sha)};
    }

    /** Geyser + Floodgate (+ Fabric API) como mods, para servidor NeoForge ou Fabric. */
    @SuppressWarnings("unchecked")
    private void instalarGeyserMod(File dir, int tipoServ, String mc) throws Exception {
        String loader = tipoServ == 2 ? "neoforge" : "fabric";
        String nomeC = tipoServ == 2 ? "NeoForge" : "Fabric";
        File mods = new File(dir, "mods");
        mods.mkdirs();
        Set<String> antigos = listaMods(dir, "mods-do-app.txt");
        Set<String> novos = new LinkedHashSet<>();
        String[][] itens = tipoServ == 3
                ? new String[][]{{"Geyser", "geyser"}, {"Floodgate", "floodgate"}, {"Fabric API", "fabric-api"}}
                : new String[][]{{"Geyser", "geyser"}, {"Floodgate", "floodgate"}};
        for (String[] it : itens) {
            // se a pasta de mods do jogador já tem esse mod, não coloca outro igual (daria mod duplicado)
            boolean jaTem = false;
            File[] jars = mods.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
            if (jars != null) {
                for (File j : jars) {
                    if (antigos.contains(j.getName())) continue;
                    String n = j.getName().toLowerCase(Locale.ROOT);
                    if (n.startsWith(it[1]) || (it[1].equals("fabric-api") && n.startsWith("fabric-api"))) jaTem = true;
                }
                if (!jaTem && it[1].equals("fabric-api")) {
                    for (String j : jarsDoMod(mods, "fabric-api")) if (!antigos.contains(j)) jaTem = true;
                }
            }
            if (jaTem) {
                log(it[0] + ": já está nos seus mods.");
                continue;
            }
            String[] arq;
            try {
                arq = arquivoModrinth(lerJson(baixarTextoUa(urlModrinth(it[1], loader, mc))));
            } catch (Exception e) {
                String velho = null;
                for (String a : antigos) if (a.toLowerCase(Locale.ROOT).startsWith(it[1])) velho = a;
                if (velho != null && new File(mods, velho).isFile()) {
                    log("Não consegui consultar o " + it[0] + " (" + e.getMessage() + "); usando o que já está lá.");
                    novos.add(velho);
                    continue;
                }
                throw new IOException("Não consegui baixar o " + it[0] + " para " + nomeC + ": " + e.getMessage());
            }
            if (arq == null) {
                if (it[1].equals("geyser")) {
                    String quais = "";
                    try {
                        Object todas = lerJson(baixarTextoUa(urlModrinth("geyser", loader, null)));
                        if (todas instanceof List && !((List<Object>) todas).isEmpty()) {
                            Object gv = caminhoJson(((List<Object>) todas).get(0), "game_versions");
                            if (gv instanceof List) quais = String.join(", ", (List<String>) (List<?>) gv);
                        }
                    } catch (Exception ignored) {
                    }
                    throw new IOException("O Geyser para " + nomeC + " não existe para o Minecraft " + mc + ".\n"
                            + (quais.isEmpty() ? "Ele só sai para a versão mais nova do Minecraft."
                            : "Hoje ele só funciona no Minecraft " + quais + ".")
                            + "\n\nTroque a versão do loadout ou desmarque \"Liberar Bedrock\".");
                }
                log("Aviso: não achei o " + it[0] + " para " + nomeC + " " + mc + ".");
                continue;
            }
            File f = new File(mods, arq[1]);
            if (!f.isFile()) {
                log("Baixando o " + it[0] + " (" + arq[1] + ")...");
                baixarArquivo(arq[0], f);
                if (arq[2] != null && !sha1(f).equalsIgnoreCase(arq[2])) {
                    f.delete();
                    throw new IOException("O " + it[0] + " baixado está corrompido. Tente de novo.");
                }
            }
            novos.add(arq[1]);
        }
        for (String a : antigos) if (!novos.contains(a)) new File(mods, a).delete();
        Files.write(dir.toPath().resolve("mods-do-app.txt"), String.join("\n", novos).getBytes(StandardCharsets.UTF_8));
        ajustarConfigGeyser(dir);
        log("Bedrock liberado no " + nomeC + ": Geyser + Floodgate instalados. Mods que adicionam blocos e itens "
                + "novos podem aparecer estranhos (ou não funcionar) para quem joga no Bedrock.");
    }

    private static final String[] CLIENTE_PREFIXOS = {
            "optifine", "oculus", "embeddium", "rubidium", "sodium", "iris", "xaero", "entityculling",
            "betterfps", "fpsreducer", "dynamiclights", "dynamic-lights", "itemphysic", "legendarytooltips",
            "mousetweaks", "controlling", "notenoughanimations", "presencefooter", "reeses", "sound-physics",
            "torohealth", "entity_model_features", "entity_texture_features", "reforgium", "fastquit",
            "enhancedblockentities", "skinlayers3d", "3dskinlayers", "dynamicfps", "betterthirdperson",
            "distanthorizons", "controllable", "shouldersurfing", "colorwheel", "immediatelyfast", "sodiumdynamiclights", "lambdynamiclights", "indium",
            "sodiumoptionsapi", "reessodiumoptions", "zume", "nvidium", "sodiumextra", "windy", "presencefootsteps"
    };

    private final List<String> modsComErro = Collections.synchronizedList(new ArrayList<>());
    /** Mods (ids) que pedem uma dependência que não existe no servidor (ex.: colorwheel pede oculus). */
    private final List<String> modIdsComDependencia = Collections.synchronizedList(new ArrayList<>());
    private static final Pattern P_DEP =
            Pattern.compile("Mod ID: '([^']+)', Requested by: '([^']+)'.*\\[MISSING\\]");
    /** "Mixin apply for mod X failed": o mod X (quase sempre só de cliente) é o culpado, não o alvo do mixin. */
    private static final Pattern P_MIXIN = Pattern.compile("Mixin apply for mod (\\S+) failed");
    /** Frame de pilha numa classe ".client." de um jar: mod de cliente sendo carregado no servidor. */
    private static final Pattern P_FRAME_CLIENTE =
            Pattern.compile("at (?:\\S+/)?[\\w.$]+\\.client\\.[\\w.$<>]+\\([^)]*\\) ~\\[([^\\]%!]+\\.jar)");
    private final List<String> jarsCulpados = Collections.synchronizedList(new ArrayList<>());

    /** Acha os .jar da pasta mods que declaram o mod com esse id (Forge: mods.toml; Fabric: fabric.mod.json). */
    private static List<String> jarsDoMod(File modsDir, String modId) {
        List<String> r = new ArrayList<>();
        File[] jars = modsDir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
        if (jars == null) return r;
        Pattern pt = Pattern.compile("modId\\s*=\\s*[\"']" + Pattern.quote(modId) + "[\"']");
        Pattern pf = Pattern.compile("\"id\"\\s*:\\s*\"" + Pattern.quote(modId) + "\"");
        for (File j : jars) {
            try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(j)) {
                ZipEntry e = z.getEntry("META-INF/neoforge.mods.toml");
                if (e == null) e = z.getEntry("META-INF/mods.toml");
                boolean achou = false;
                if (e != null) {
                    // só vale o bloco [[mods]] do próprio jar (nos blocos [[dependencies...]] ele é só citado)
                    for (String seg : lerTexto(z, e).split("(?=\\[\\[)")) {
                        if (seg.startsWith("[[mods]]") && pt.matcher(seg).find()) {
                            achou = true;
                            break;
                        }
                    }
                }
                if (!achou) {
                    e = z.getEntry("fabric.mod.json");
                    if (e != null && pf.matcher(lerTexto(z, e)).find()) achou = true;
                }
                if (achou) r.add(j.getName());
            } catch (Exception ignored) {
            }
        }
        return r;
    }

    private static String lerTexto(java.util.zip.ZipFile z, ZipEntry e) throws IOException {
        try (InputStream in = z.getInputStream(e)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
    private volatile File dirAtual;
    private static final Pattern P_ERRO = Pattern.compile("^\\s*(\\S.*?\\.jar)\\s*\\|.*\\|\\s*ERRO");

    /** Tira os mods do servidor e lembra deles para não serem copiados de novo. */
    private void ignorarMods(File dir, List<String> jars) {
        try {
            Path lista = dir.toPath().resolve("mods-ignorados.txt");
            Set<String> todos = new LinkedHashSet<>();
            if (Files.exists(lista)) todos.addAll(Files.readAllLines(lista, StandardCharsets.UTF_8));
            todos.addAll(jars);
            Files.write(lista, todos, StandardCharsets.UTF_8);
            for (String j : jars) {
                File f = new File(new File(dir, "mods"), j);
                if (f.exists() && !f.delete()) log("Não consegui remover " + f);
            }
            log("Removidos do servidor: " + String.join(", ", jars));
        } catch (IOException e) {
            log("Não consegui atualizar a lista de mods ignorados: " + e.getMessage());
        }
    }

    private static boolean soCliente(String nome) {
        String n = nome.toLowerCase(Locale.ROOT).replace("_", "").replace(" ", "");
        for (String p : CLIENTE_PREFIXOS) {
            if (n.startsWith(p.replace("_", "")) || n.contains("minimap") || n.contains("shader")) return true;
        }
        return false;
    }

    private static final Pattern P_FALHOU_CARGA =
            Pattern.compile("^\\s*(.+?) \\(([\\w.-]+)\\) has failed to load correctly");
    private volatile String modQueFalhou;
    private volatile boolean encerrandoTravado;

    /**
     * O Forge às vezes escreve "Failed to start the minecraft server" e fica parado sem fechar (sobram threads
     * de mods). A Fogueira esperava para sempre. Agora anota qual mod falhou e, se o processo não fechar sozinho
     * em 15 s, fecha ele para o diagnóstico de mods só de cliente aparecer.
     */
    private void verificarFalhaDeCarga(Process p, String linha, File dir) {
        if (online) return;
        String l = limparCores(linha);
        Matcher m = P_FALHOU_CARGA.matcher(l);
        if (m.find()) {
            modQueFalhou = m.group(2);
            return;
        }
        String id = modQueFalhou;
        if (id != null && (l.contains("invalid dist DEDICATED_SERVER") || l.contains("net/minecraft/client/"))) {
            modQueFalhou = null;
            for (String j : jarsDoMod(new File(dir, "mods"), id)) if (!jarsCulpados.contains(j)) jarsCulpados.add(j);
        }
        if ((l.contains("Failed to start the minecraft server") || l.contains("LoadingFailedException"))
                && !encerrandoTravado) {
            encerrandoTravado = true;
            new Thread(() -> {
                try {
                    if (!p.waitFor(15, TimeUnit.SECONDS)) {
                        log("O servidor falhou ao abrir e ficou parado. Fechando para ver o que aconteceu...");
                        matarArvore(p);
                    }
                } catch (InterruptedException ignored) {
                }
                encerrandoTravado = false;
            }, "falha-de-carga").start();
        }
    }

    private static final Pattern P_BLOCO_MOD = Pattern.compile("(?m)^-- Mod loading issue for: (\\S+) --$");
    private static final Pattern P_MOD_FILE = Pattern.compile("(?im)^\\s*Mod file:\\s*(.+?\\.jar)\\s*$");
    private static final Pattern P_FALHA_NOME = Pattern.compile("(?m)Failure message: (.+?) \\([\\w.-]+\\) has failed");
    private static final Pattern P_FRAME_MODULO = Pattern.compile("^\\s*at TRANSFORMER/([\\w.-]+)@");
    private static final Pattern P_MIXIN_DE = Pattern.compile("from mod ([\\w.-]+)");

    /**
     * Lê os blocos "-- Mod loading issue for: X --" do crash report (NeoForge/Forge) e devolve os jars culpados
     * por carregar coisa de cliente no servidor (jar -> nome do mod). Se o erro aconteceu dentro de um mixin de
     * OUTRO mod (ex.: um addon que mexe no FTB Library), o culpado é esse outro mod, não a vítima.
     */
    static Map<String, String> culpadosDoCrash(String texto, File modsDir) {
        Map<String, String> r = new LinkedHashMap<>();
        if (texto == null) return r;
        Matcher m = P_BLOCO_MOD.matcher(texto);
        List<int[]> blocos = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        while (m.find()) {
            blocos.add(new int[]{m.start(), m.end()});
            ids.add(m.group(1));
        }
        for (int i = 0; i < blocos.size(); i++) {
            int fim = i + 1 < blocos.size() ? blocos.get(i + 1)[0] : texto.length();
            int sys = texto.indexOf("\n-- ", blocos.get(i)[1]);
            if (sys > 0 && sys < fim) fim = sys;
            String bloco = texto.substring(blocos.get(i)[1], fim);
            boolean cliente = bloco.contains("invalid dist DEDICATED_SERVER") || bloco.contains("net/minecraft/client/")
                    || bloco.contains("is only present on the client");
            if (!cliente) continue;
            String id = ids.get(i);
            // procura um mixin de outro mod entre o erro e o primeiro frame do próprio mod
            String outro = null;
            int st = bloco.lastIndexOf("Stacktrace:");
            if (st >= 0) {
                for (String l : bloco.substring(st).split("\n")) {
                    Matcher mm = P_FRAME_MODULO.matcher(l);
                    if (!mm.find()) continue;
                    if (mm.group(1).equals(id)) break;
                    Matcher mx = P_MIXIN_DE.matcher(l);
                    while (mx.find()) {
                        if (!mx.group(1).equals(id) && !mx.group(1).equals(mm.group(1))) {
                            outro = mx.group(1);
                            break;
                        }
                    }
                    if (outro != null) break;
                }
            }
            if (outro != null && modsDir != null) {
                List<String> js = jarsDoMod(modsDir, outro);
                if (!js.isEmpty()) {
                    for (String j : js) r.putIfAbsent(j, outro);
                    continue;
                }
            }
            Matcher mf = P_MOD_FILE.matcher(bloco);
            if (!mf.find()) continue;
            String jar = mf.group(1).replace('\\', '/');
            jar = jar.substring(jar.lastIndexOf('/') + 1);
            Matcher mn = P_FALHA_NOME.matcher(bloco);
            r.putIfAbsent(jar, mn.find() ? mn.group(1) : id);
        }
        return r;
    }

    /** sha1 -> "client" | "server" | "both" | "?" (lado dos mods segundo o Modrinth), guardado entre execuções. */
    private static final File CACHE_LADOS = new File(System.getProperty("user.home"),
            ".servidor-minecraft" + File.separator + "lados-dos-mods.properties");

    /**
     * Pergunta ao Modrinth (pelo hash do arquivo) quais mods da pasta não rodam em servidor
     * (server_side = "unsupported"). Sem internet ou mod fora do Modrinth: não marca nada.
     */
    @SuppressWarnings("unchecked")
    private Set<String> soClienteModrinth(File[] jars) {
        Set<String> r = new HashSet<>();
        Properties cache = new Properties();
        if (CACHE_LADOS.isFile()) {
            try (InputStream in = new FileInputStream(CACHE_LADOS)) {
                cache.load(in);
            } catch (IOException ignored) {
            }
        }
        Map<String, String> hashDe = new LinkedHashMap<>(); // jar -> sha1
        List<String> faltam = new ArrayList<>();
        for (File j : jars) {
            String chave = j.getName() + "|" + j.length() + "|" + j.lastModified();
            try {
                String[] c = cacheHashMods.get(chave);
                if (c == null) {
                    c = new String[]{sha1(j)};
                    cacheHashMods.put(chave, c);
                }
                hashDe.put(j.getName(), c[0]);
                if (cache.getProperty(c[0]) == null) faltam.add(c[0]);
            } catch (Exception ignored) {
            }
        }
        if (!faltam.isEmpty()) {
            try {
                StringBuilder body = new StringBuilder("{\"algorithm\":\"sha1\",\"hashes\":[");
                for (int i = 0; i < faltam.size(); i++) body.append(i > 0 ? "," : "").append('"').append(faltam.get(i)).append('"');
                body.append("]}");
                HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create("https://api.modrinth.com/v2/version_files"))
                        .header("User-Agent", UA).header("Content-Type", "application/json")
                        .timeout(Duration.ofSeconds(15))
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofString());
                Map<String, String> projDe = new HashMap<>(); // sha1 -> project_id
                if (resp.statusCode() / 100 == 2) {
                    Object o = lerJson(resp.body());
                    if (o instanceof Map) {
                        for (Map.Entry<String, Object> e : ((Map<String, Object>) o).entrySet()) {
                            String pid = txt(caminhoJson(e.getValue(), "project_id"));
                            if (pid != null) projDe.put(e.getKey(), pid);
                        }
                    }
                    Map<String, String> lado = new HashMap<>(); // project_id -> lado
                    List<String> pids = new ArrayList<>(new LinkedHashSet<>(projDe.values()));
                    for (int ini = 0; ini < pids.size(); ini += 100) {
                        StringBuilder sb = new StringBuilder("[");
                        for (String id : pids.subList(ini, Math.min(pids.size(), ini + 100)))
                            sb.append(sb.length() > 1 ? "," : "").append('"').append(id).append('"');
                        sb.append("]");
                        Object ps = lerJson(baixarTextoUa("https://api.modrinth.com/v2/projects?ids="
                                + URLEncoder.encode(sb.toString(), StandardCharsets.UTF_8)));
                        if (ps instanceof List) {
                            for (Object p : (List<Object>) ps) {
                                String srv = txt(caminhoJson(p, "server_side"));
                                String cli = txt(caminhoJson(p, "client_side"));
                                lado.put(txt(caminhoJson(p, "id")), "unsupported".equals(srv) ? "client"
                                        : "unsupported".equals(cli) ? "server" : "both");
                            }
                        }
                    }
                    for (String h : faltam) {
                        String pid = projDe.get(h);
                        cache.setProperty(h, pid == null ? "?" : lado.getOrDefault(pid, "?"));
                    }
                    CACHE_LADOS.getParentFile().mkdirs();
                    try (OutputStream out = new FileOutputStream(CACHE_LADOS)) {
                        cache.store(out, "Lado dos mods segundo o Modrinth (sha1 = client/server/both/?)");
                    }
                }
            } catch (Exception e) {
                log("Não consegui consultar o Modrinth para separar os mods de cliente (" + e.getMessage() + ").");
            }
        }
        for (Map.Entry<String, String> e : hashDe.entrySet())
            if ("client".equals(cache.getProperty(e.getValue()))) r.add(e.getKey());
        return r;
    }

    /** ids dos mods declarados num jar (neoforge.mods.toml / mods.toml / fabric.mod.json). */
    private static List<String> idsDoJar(File jar) {
        List<String> r = new ArrayList<>();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar)) {
            for (String n : new String[]{"META-INF/neoforge.mods.toml", "META-INF/mods.toml"}) {
                ZipEntry e = z.getEntry(n);
                if (e == null) continue;
                for (String seg : lerTexto(z, e).split("(?=\\[\\[)")) {
                    if (!seg.startsWith("[[mods]]")) continue;
                    Matcher m = Pattern.compile("modId\\s*=\\s*[\"']([^\"']+)[\"']").matcher(seg);
                    if (m.find()) r.add(m.group(1));
                }
                return r;
            }
            ZipEntry e = z.getEntry("fabric.mod.json");
            if (e != null) {
                Matcher m = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"").matcher(lerTexto(z, e));
                if (m.find()) r.add(m.group(1));
            }
        } catch (Exception ignored) {
        }
        return r;
    }

    /** Algum mod que vai pro servidor exige (fora do lado cliente) um destes ids? Então ele precisa ficar. */
    private static Set<String> idsExigidosPeloServidor(Collection<File> jars) {
        Set<String> r = new HashSet<>();
        Pattern pid = Pattern.compile("modId\\s*=\\s*[\"']([^\"']+)[\"']");
        for (File j : jars) {
            try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(j)) {
                ZipEntry e = z.getEntry("META-INF/neoforge.mods.toml");
                if (e == null) e = z.getEntry("META-INF/mods.toml");
                if (e == null) continue;
                for (String seg : lerTexto(z, e).split("(?=\\[\\[)")) {
                    if (!seg.startsWith("[[dependencies")) continue;
                    String s = seg.replace(" ", "");
                    boolean obrig = s.contains("mandatory=true") || s.contains("type=\"required\"") || s.contains("type='required'");
                    boolean soCli = s.contains("side=\"CLIENT\"") || s.contains("side='CLIENT'");
                    Matcher m = pid.matcher(seg);
                    if (obrig && !soCli && m.find()) r.add(m.group(1));
                }
            } catch (Exception ignored) {
            }
        }
        return r;
    }

    /** Deixa a pasta mods do servidor igual à do jogo (menos os mods só de cliente). */
    private void copiarMods(File dir, String modsDir, boolean pularCliente) throws IOException {
        File origem = new File(modsDir);
        File destino = new File(dir, "mods");
        if (!destino.exists() && !destino.mkdirs()) throw new IOException("Não consegui criar " + destino);
        File[] jars = origem.isDirectory() ? origem.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar")) : null;
        if (jars == null) {
            throw new IOException("Não encontrei a pasta de mods: " + modsDir
                    + "\nEscolha a pasta \"mods\" do seu jogo no campo \"Pasta de mods\" "
                    + "(com o Minecraft aberto, o botão Detectar preenche sozinho).");
        }
        Set<String> ignorados = new HashSet<>();
        try {
            Path lista = dir.toPath().resolve("mods-ignorados.txt");
            if (Files.exists(lista)) ignorados.addAll(Files.readAllLines(lista, StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
        Set<String> mantidos = new HashSet<>();
        List<String> pulados = new ArrayList<>();
        int copiados = 0;
        Set<String> cliente = new HashSet<>();
        if (pularCliente) {
            for (File f : jars) if (soCliente(f.getName()) || soClienteFabric(f)) cliente.add(f.getName());
            Set<String> modrinth = soClienteModrinth(jars);
            if (!modrinth.isEmpty()) {
                // não tira um mod que outro mod do servidor exige
                List<File> resto = new ArrayList<>();
                for (File f : jars) if (!cliente.contains(f.getName()) && !modrinth.contains(f.getName())) resto.add(f);
                Set<String> exigidos = idsExigidosPeloServidor(resto);
                for (File f : jars) {
                    if (!modrinth.contains(f.getName())) continue;
                    boolean precisa = false;
                    for (String id : idsDoJar(f)) if (exigidos.contains(id)) precisa = true;
                    if (!precisa) cliente.add(f.getName());
                }
            }
        }
        for (File f : jars) {
            if (ignorados.contains(f.getName()) || cliente.contains(f.getName())) {
                pulados.add(f.getName());
                continue;
            }
            File alvo = new File(destino, f.getName());
            mantidos.add(f.getName());
            if (!alvo.exists() || alvo.length() != f.length()) {
                Files.copy(f.toPath(), alvo.toPath(), StandardCopyOption.REPLACE_EXISTING);
                copiados++;
            }
        }
        Set<String> doApp = modsDoApp(dir);
        File[] antigos = destino.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
        if (antigos != null) {
            for (File a : antigos) {
                if (!mantidos.contains(a.getName()) && !doApp.contains(a.getName())) a.delete();
            }
        }
        if (mantidos.isEmpty() && AUTOTESTE == null) {
            throw new IOException("Nenhum mod foi copiado de " + modsDir
                    + ". O servidor abriria sem mods e ninguém conseguiria entrar com os seus mods.");
        }
        log("Mods: " + mantidos.size() + " no servidor (" + copiados + " copiados agora).");
        if (!pulados.isEmpty()) {
            log("Mods só de cliente que NÃO foram copiados: " + String.join(", ", pulados));
            log("Se o servidor reclamar de um mod faltando, copie-o manualmente para: " + destino);
        }
    }

    private void servidorEncerrado(int codigo) {
        boolean codigoCrash = false;
        pararTimerBackup();
        final int pa = portaAberta;
        portaAberta = -1;
        if (pa > 0) new Thread(() -> Upnp.fechar(pa), "upnp-fechar").start();
        servidor = null;
        setRodando(false);
        resetarVisualParado();
        definirStatus(codigo == 0 ? "Parado" : "Parado (erro) — o servidor fechou com código " + codigo);
        localField.setText("");
        lanField.setText("");
        vpnField.setText("");
        pararTunel();
        tunelField.setText("");
        publicoField.setText("");
        bedrockField.setText("");
        if (bedrockAtivo && pa > 0) {
            final int pb = portaBedrock;
            new Thread(() -> Upnp.fechar(pb, "UDP"), "upnp-fechar-udp").start();
        }
        log("Servidor encerrado (código " + codigo + " / 0x" + Integer.toHexString(codigo).toUpperCase() + ").");
        if (codigo == 0 && System.currentTimeMillis() - inicioMs < 60_000 && dirAtual != null) {
            File[] crs = new File(dirAtual, "crash-reports").listFiles((d, n) -> n.endsWith(".txt"));
            if (crs != null) for (File f : crs) if (f.lastModified() >= inicioMs - 5000) codigoCrash = true;
        }
        if ((codigo != 0 || codigoCrash) && System.currentTimeMillis() - inicioMs < 60_000) {
            log("O servidor fechou logo depois de iniciar. Leia as linhas acima deste aviso: a causa "
                    + "(mod incompatível, Java errado, pouca memória, porta ocupada) aparece lá.");
        }
        if (backupEncerrarChk.isSelected() && System.currentTimeMillis() - inicioMs > 60_000) {
            executarBackup(null, true);
        }
        List<String> falhos;
        synchronized (modsComErro) {
            falhos = new ArrayList<>(new LinkedHashSet<>(modsComErro));
            modsComErro.clear();
        }
        File dirServ = dirAtual;
        List<String> semDependencia;
        synchronized (modIdsComDependencia) {
            semDependencia = new ArrayList<>(new LinkedHashSet<>(modIdsComDependencia));
            modIdsComDependencia.clear();
        }
        if (dirServ != null) {
            for (String id : semDependencia) {
                for (String jar : jarsDoMod(new File(dirServ, "mods"), id)) {
                    if (!falhos.contains(jar)) falhos.add(jar);
                }
            }
        }
        // Culpados identificados com certeza (mixin de cliente, dependência ausente, classe de cliente)
        // substituem a lista genérica: os outros "ERRO" (ex.: Create, Framework) são só vítimas.
        List<String> culpados = new ArrayList<>();
        synchronized (jarsCulpados) {
            for (String j : jarsCulpados) {
                String nome = new File(j).getName();
                if (!culpados.contains(nome) && dirServ != null && new File(dirServ, "mods/" + nome).isFile())
                    culpados.add(nome);
            }
            jarsCulpados.clear();
        }
        if (dirServ != null) {
            for (String id : semDependencia)
                for (String jar : jarsDoMod(new File(dirServ, "mods"), id))
                    if (!culpados.contains(jar)) culpados.add(jar);
        }
        // NeoForge 1.20.5+ / Forge: o crash report diz exatamente quais mods carregaram coisa de cliente
        Map<String, String> doCrash = new LinkedHashMap<>();
        boolean crashNovo = false;
        if (dirServ != null) {
            File[] crs = new File(dirServ, "crash-reports").listFiles((d, n) -> n.endsWith(".txt"));
            if (crs != null) for (File f : crs) if (f.lastModified() >= inicioMs - 5000) crashNovo = true;
            for (Map.Entry<String, String> e : culpadosDoCrash(textoDoCrash(dirServ), new File(dirServ, "mods")).entrySet())
                if (new File(dirServ, "mods/" + e.getKey()).isFile()) doCrash.put(e.getKey(), e.getValue());
        }
        if (!doCrash.isEmpty()) {
            culpados = new ArrayList<>(doCrash.keySet());
            if (dirServ != null)
                for (String id : semDependencia)
                    for (String jar : jarsDoMod(new File(dirServ, "mods"), id))
                        if (!culpados.contains(jar)) culpados.add(jar);
        }
        if (!culpados.isEmpty()) falhos = culpados;
        if (falhos.isEmpty() && (codigo != 0 || crashNovo)) explicarCrash(codigo, dirServ);
        if (!falhos.isEmpty() && dirServ != null) {
            for (String j : falhos) log("Mod com erro no servidor: " + j + (doCrash.containsKey(j) ? " (" + doCrash.get(j) + ")" : ""));
        }
        if (!falhos.isEmpty() && dirServ != null && AUTOTESTE == null) {
            List<String> linhas = new ArrayList<>();
            for (String j : falhos) linhas.add("• " + (doCrash.containsKey(j) ? doCrash.get(j) + "   (" + j + ")" : j));
            int r = JOptionPane.showConfirmDialog(this,
                    "Estes mods só funcionam no jogo (visuais, músicas, menus) e impediram o servidor de abrir:\n\n"
                            + String.join("\n", linhas)
                            + "\n\nTirar do servidor e tentar de novo?\n"
                            + "(Eles continuam no seu jogo e no dos amigos; só o servidor não carrega.)",
                    "Mods só de cliente", JOptionPane.YES_NO_OPTION);
            if (r == JOptionPane.YES_OPTION) {
                ignorarMods(dirServ, falhos);
                iniciar();
            }
        }
    }

    // ------------------------------------------------ Download do server.jar

    private File prepararJar(File dir, String versao) throws Exception {
        String urlVersao;
        synchronized (versoes) {
            urlVersao = versoes.get(versao);
        }
        if (urlVersao == null) {
            throw new IOException("Versão desconhecida: " + versao
                    + ". Confira o número (ex.: 1.21.4) e sua conexão com a internet.");
        }
        String vj = baixarTexto(urlVersao);

        int d = vj.indexOf("\"downloads\"");
        int s = d < 0 ? -1 : vj.indexOf("\"server\"", d);
        if (s < 0) throw new IOException("A Mojang não publica servidor oficial para a versão " + versao + ".");
        int ini = vj.indexOf('{', s);
        int fim = vj.indexOf('}', ini);
        String bloco = vj.substring(ini, fim);
        String sha1 = grupo(bloco, "\"sha1\"\\s*:\\s*\"([0-9a-fA-F]+)\"");
        String url = grupo(bloco, "\"url\"\\s*:\\s*\"([^\"]+)\"");
        if (sha1 == null || url == null) throw new IOException("Não consegui ler os dados do servidor " + versao + ".");

        File jar = new File(dir, "server.jar");
        if (jar.exists() && sha1(jar).equalsIgnoreCase(sha1)) {
            log("server.jar já baixado e verificado.");
            return jar;
        }
        log("Baixando o servidor oficial da Mojang...");
        File tmp = new File(dir, "server.jar.part");
        HttpResponse<Path> r = http.send(
                HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "Fogueira/1.0").build(),
                HttpResponse.BodyHandlers.ofFile(tmp.toPath()));
        if (r.statusCode() != 200) {
            tmp.delete();
            throw new IOException("Falha no download (HTTP " + r.statusCode() + ").");
        }
        if (!sha1(tmp).equalsIgnoreCase(sha1)) {
            tmp.delete();
            throw new IOException("O arquivo baixado está corrompido (SHA-1 não confere). Tente de novo.");
        }
        Files.move(tmp.toPath(), jar.toPath(), StandardCopyOption.REPLACE_EXISTING);
        log("Download concluído e verificado.");
        return jar;
    }

    private void aceitarEula(File dir) throws Exception {
        File eula = new File(dir, "eula.txt");
        if (eula.exists() && Files.readString(eula.toPath()).replace(" ", "").contains("eula=true")) return;
        final boolean[] ok = {AUTOTESTE != null};
        if (!ok[0]) SwingUtilities.invokeAndWait(() -> {
            int r = JOptionPane.showConfirmDialog(this,
                    "Para rodar um servidor é preciso aceitar o EULA do Minecraft:\n"
                            + "https://aka.ms/MinecraftEULA\n\nVocê aceita?",
                    "EULA do Minecraft", JOptionPane.YES_NO_OPTION);
            ok[0] = r == JOptionPane.YES_OPTION;
        });
        if (!ok[0]) throw new IOException("É preciso aceitar o EULA do Minecraft para abrir o servidor.");
        Files.writeString(eula.toPath(), "eula=true\n");
    }

    /**
     * Ajustes de memória da JVM bem conhecidos para servidores de Minecraft (flags do Aikar, sem AlwaysPreTouch,
     * que reservaria toda a RAM de uma vez). Menos travadinhas de coleta de lixo com muitos mods.
     */
    static List<String> flagsDesempenho(int ramMb) {
        boolean grande = ramMb > 12 * 1024;
        return List.of("-XX:+UseG1GC", "-XX:+ParallelRefProcEnabled", "-XX:MaxGCPauseMillis=200",
                "-XX:+UnlockExperimentalVMOptions", "-XX:+DisableExplicitGC",
                "-XX:G1NewSizePercent=" + (grande ? 40 : 30), "-XX:G1MaxNewSizePercent=" + (grande ? 50 : 40),
                "-XX:G1HeapRegionSize=" + (grande ? "16M" : "8M"), "-XX:G1ReservePercent=" + (grande ? 15 : 20),
                "-XX:G1HeapWastePercent=5", "-XX:G1MixedGCCountTarget=4",
                "-XX:InitiatingHeapOccupancyPercent=" + (grande ? 20 : 15), "-XX:G1MixedGCLiveThresholdPercent=90",
                "-XX:SurvivorRatio=32", "-XX:+PerfDisableSharedMem", "-XX:MaxTenuringThreshold=1");
    }

    /**
     * server.properties mais leve para modpack: grava chunks sem esperar o disco, não derruba o servidor num pico
     * de lag (o "watchdog" mata depois de 60 s) e, se a distância ainda está no padrão 10, usa 8 de visão e 6 de
     * simulação (o que mais pesa com centenas de mods). Valores que o dono mudou não são tocados.
     */
    private void otimizarProps(File dir, boolean modpack) {
        try {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("sync-chunk-writes", "false");
            if (modpack) {
                m.put("max-tick-time", "-1");
                Properties atual = new Properties();
                File sp = new File(dir, "server.properties");
                if (sp.isFile()) try (Reader r = new InputStreamReader(new FileInputStream(sp), StandardCharsets.ISO_8859_1)) {
                    atual.load(r);
                }
                if ("10".equals(atual.getProperty("view-distance", "10"))) m.put("view-distance", "8");
                if ("10".equals(atual.getProperty("simulation-distance", "10"))) m.put("simulation-distance", "6");
            }
            atualizarProps(dir, m);
            log("Otimizações: " + String.join(", ", m.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                    .collect(Collectors.toList())) + ".");
        } catch (IOException e) {
            log("Não consegui aplicar as otimizações no server.properties: " + e.getMessage());
        }
    }

    private void configurarPorta(File dir, int porta) throws IOException {
        atualizarProps(dir, Map.of("server-port", String.valueOf(porta),
                "online-mode", pirataChk.isSelected() ? "false" : "true"));
        if (pirataChk.isSelected()) log("Modo não original ATIVO (online-mode=false): contas piratas podem entrar.");
    }

    /** Muda (ou acrescenta) valores no server.properties sem mexer no resto do arquivo. */
    private static void atualizarProps(File dir, Map<String, String> valores) throws IOException {
        Path pp = dir.toPath().resolve("server.properties");
        List<String> linhas = Files.exists(pp)
                ? new ArrayList<>(Files.readAllLines(pp, StandardCharsets.ISO_8859_1))
                : new ArrayList<>();
        for (Map.Entry<String, String> e : valores.entrySet()) {
            String novaLinha = e.getKey() + "=" + escaparProp(e.getValue());
            boolean achou = false;
            for (int i = 0; i < linhas.size(); i++) {
                if (linhas.get(i).startsWith(e.getKey() + "=")) {
                    linhas.set(i, novaLinha);
                    achou = true;
                }
            }
            if (!achou) linhas.add(novaLinha);
        }
        Files.write(pp, linhas, StandardCharsets.ISO_8859_1);
    }

    /** Escreve o valor do jeito que o Minecraft lê (caracteres especiais viram \\uXXXX). */
    private static String escaparProp(String s) {
        StringBuilder sb = new StringBuilder();
        for (char ch : (s == null ? "" : s).toCharArray()) {
            if (ch == '\\') sb.append("\\\\");
            else if (ch == '\n' || ch == '\r') sb.append(' ');
            else if (ch > 126) sb.append(String.format("\\u%04x", (int) ch));
            else sb.append(ch);
        }
        return sb.toString();
    }

    // ------------------------------------------------ Endereços (IP:porta)

    private void mostrarEnderecos(int porta) {
        SwingUtilities.invokeLater(() -> {
            localField.setText("localhost:" + porta);
            String lan = ipLan();
            lanField.setText(lan != null ? lan + ":" + porta : "não encontrado");
            vpnField.setText(textoRedesVirtuais(porta));
            tunelField.setText(tunelChk.isSelected() ? "liga quando o servidor ficar online..."
                    : "desligado (marque \"Túnel playit.gg\" acima)");
            publicoField.setText("buscando...");
            bedrockField.setText(bedrockAtivo ? (lan != null ? lan : "localhost") + "   porta " + portaBedrock
                    + " (aguarde o servidor ficar online)" : "desligado");
        });
        new Thread(() -> {
            String texto;
            try {
                String ip = baixarTexto("https://api.ipify.org").trim();
                texto = ip + ":" + porta;
            } catch (Exception e) {
                texto = "indisponível (sem internet?)";
            }
            final String t = texto;
            SwingUtilities.invokeLater(() -> {
                if (servidor != null) publicoField.setText(t);
            });
        }).start();
    }

    /** Testa o servidor, tenta abrir a porta no roteador (UPnP) e avisa se a internet do usuário bloqueia conexões. */
    private void diagnosticar(int porta) {
        log("--- Diagnóstico de conexão (porta " + porta + ") ---");
        try (Socket t = new Socket()) {
            t.connect(new InetSocketAddress("127.0.0.1", porta), 2000);
            log("OK: o servidor está aceitando conexões neste PC (localhost:" + porta + ").");
        } catch (IOException e) {
            log("FALHA: nada responde em localhost:" + porta + ". O servidor ainda está carregando ou caiu. "
                    + "Espere aparecer \"Done\" no console; amigos só conseguem entrar depois disso.");
            return;
        }
        String lan = ipLan();
        String pub = null;
        try {
            pub = baixarTexto("https://api.ipify.org").trim();
        } catch (Exception ignored) {
        }
        log("IP da rede local: " + (lan != null ? lan : "?") + "   IP público: " + (pub != null ? pub : "?"));
        List<String[]> vpns = redesVirtuais();
        for (String[] v : vpns) {
            log("OK: rede virtual " + v[0] + " ligada. Amigos nessa rede entram por " + v[1] + ":" + porta
                    + (v[0].startsWith("NordVPN") ? " (no app do NordVPN, deixe Meshnet ligado e permita o tráfego de entrada do seu amigo)." : "."));
        }
        liberarFirewall(porta);
        String msg;
        String ipRoteador = null;
        try {
            ipRoteador = Upnp.abrir(porta, lan);
            portaAberta = porta;
            msg = "OK: porta " + porta + " aberta automaticamente no roteador (UPnP).";
        } catch (Exception e) {
            msg = "Não consegui abrir a porta sozinho no roteador (" + e.getMessage() + ").";
        }
        log(msg);
        if (bedrockAtivo) {
            liberarFirewallUdp(portaBedrock);
            try {
                Upnp.abrir(portaBedrock, lan, "UDP");
                log("OK: porta Bedrock " + portaBedrock + " (UDP) aberta no roteador.");
            } catch (Exception e) {
                log("Não consegui abrir a porta Bedrock " + portaBedrock + " (UDP) no roteador (" + e.getMessage() + ").");
            }
            log("Bedrock: no celular/console, vá em Jogar > Servidores > Adicionar servidor, com o IP "
                    + (lan != null ? lan : "do seu PC") + " (mesma rede) e a porta " + portaBedrock + ".");
        }
        boolean cgnat = ipRoteador != null && Upnp.ipPrivadoOuCgnat(ipRoteador);
        if (!cgnat && ipRoteador != null && pub != null && !ipRoteador.equals(pub)) cgnat = true;
        if (cgnat) {
            log("ATENÇÃO: sua operadora usa CGNAT (o roteador tem IP " + ipRoteador + ", diferente do público "
                    + pub + "). Nesse caso amigos NÃO conseguem entrar pelo IP público, mesmo com a porta aberta.");
        }
        final String pubF = pub;
        final boolean cgnatF = cgnat;
        final boolean naoAbre = ipRoteador == null || cgnat;
        SwingUtilities.invokeLater(() -> {
            if (servidor != null && pubF != null) publicoField.setText(pubF + ":" + porta + (naoAbre
                    ? "  (não funciona na sua internet: " + (cgnatF ? "operadora usa CGNAT" : "porta não abriu")
                    + ", use a rede virtual)" : "  (porta aberta)"));
        });
        if (naoAbre && !vpns.isEmpty()) {
            log("Use a rede virtual: passe ao seu amigo " + vpns.get(0)[1] + ":" + porta + " (" + vpns.get(0)[0] + ").");
        } else if (ipRoteador == null || cgnat) {
            log("SOLUÇÃO que funciona em qualquer internet: use uma rede virtual.\n"
                    + "  1) Você e seu amigo instalam o Radmin VPN (gratuito) ou ZeroTier.\n"
                    + "  2) Entrem na mesma rede (nome + senha que você criar).\n"
                    + "  3) Seu amigo conecta no IP virtual do seu PC (Radmin: 26.x.x.x) + :" + porta + ".\n"
                    + "  (Alternativa: Playit.gg, que cria um endereço público sem abrir porta.)");
        } else {
            log("Passe ao seu amigo: " + (pub != null ? pub : "seu IP público") + ":" + porta
                    + "  (mesma versão do jogo e os mesmos mods).");
        }
        log("--- fim do diagnóstico ---");
    }

    /** Tenta liberar a porta no Firewall do Windows (precisa de administrador; se falhar, só avisa). */
    private void liberarFirewall(int porta) {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) return;
        try {
            Process pr = new ProcessBuilder("netsh", "advfirewall", "firewall", "add", "rule",
                    "name=MineServer-" + porta, "dir=in", "action=allow", "protocol=TCP",
                    "localport=" + porta).redirectErrorStream(true).start();
            String saida = new String(pr.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset());
            if (pr.waitFor() == 0) log("Firewall do Windows: porta " + porta + " liberada.");
            else log("Firewall do Windows: não consegui liberar sozinho (abra o app como administrador ou "
                    + "permita o Java quando o Windows perguntar). " + saida.trim());
        } catch (Exception e) {
            log("Firewall do Windows: não consegui verificar (" + e.getMessage() + ").");
        }
    }

    /** Abre portas no roteador por UPnP (sem bibliotecas externas). */
    static final class Upnp {
        private static String controlUrl;
        private static String servico;

        private static void descobrir() throws IOException {
            String msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n"
                    + "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n";
            String location = null;
            try (DatagramSocket ds = new DatagramSocket()) {
                ds.setSoTimeout(2500);
                byte[] b = msg.getBytes(StandardCharsets.US_ASCII);
                ds.send(new DatagramPacket(b, b.length, InetAddress.getByName("239.255.255.250"), 1900));
                byte[] buf = new byte[2048];
                long fim = System.currentTimeMillis() + 3000;
                while (location == null && System.currentTimeMillis() < fim) {
                    DatagramPacket resp = new DatagramPacket(buf, buf.length);
                    ds.receive(resp);
                    String r = new String(resp.getData(), 0, resp.getLength(), StandardCharsets.US_ASCII);
                    Matcher m = Pattern.compile("(?im)^location:\\s*(\\S+)").matcher(r);
                    if (m.find()) location = m.group(1);
                }
            } catch (java.net.SocketTimeoutException e) {
                throw new IOException("roteador sem UPnP ligado");
            }
            if (location == null) throw new IOException("roteador sem UPnP ligado");
            String xml = http(location, "GET", null, null);
            Matcher m = Pattern.compile("(?s)<serviceType>(urn:schemas-upnp-org:service:WAN(?:IP|PPP)Connection:1)"
                    + "</serviceType>.*?<controlURL>([^<]+)</controlURL>").matcher(xml);
            if (!m.find()) throw new IOException("roteador sem serviço de conexão");
            servico = m.group(1);
            String cu = m.group(2).trim();
            controlUrl = cu.startsWith("http") ? cu : new java.net.URL(new java.net.URL(location), cu).toString();
        }

        private static String http(String url, String metodo, String acao, String corpo) throws IOException {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(4000);
            c.setRequestMethod(metodo);
            if (corpo != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
                c.setRequestProperty("SOAPAction", "\"" + servico + "#" + acao + "\"");
                c.getOutputStream().write(corpo.getBytes(StandardCharsets.UTF_8));
            }
            int cod = c.getResponseCode();
            InputStream in = cod >= 400 ? c.getErrorStream() : c.getInputStream();
            String txt = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (cod >= 400) throw new IOException("roteador recusou (HTTP " + cod + ")");
            return txt;
        }

        private static String soap(String acao, String args) throws IOException {
            String corpo = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                    + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:" + acao
                    + " xmlns:u=\"" + servico + "\">" + args + "</u:" + acao + "></s:Body></s:Envelope>";
            return http(controlUrl, "POST", acao, corpo);
        }

        /** Abre a porta TCP e devolve o IP externo que o roteador declara. */
        static String abrir(int porta, String ipLan) throws IOException {
            return abrir(porta, ipLan, "TCP");
        }

        static String abrir(int porta, String ipLan, String proto) throws IOException {
            if (ipLan == null) throw new IOException("IP local não encontrado");
            descobrir();
            soap("AddPortMapping", "<NewRemoteHost></NewRemoteHost><NewExternalPort>" + porta
                    + "</NewExternalPort><NewProtocol>" + proto + "</NewProtocol><NewInternalPort>" + porta
                    + "</NewInternalPort><NewInternalClient>" + ipLan + "</NewInternalClient>"
                    + "<NewEnabled>1</NewEnabled><NewPortMappingDescription>MineServer"
                    + "</NewPortMappingDescription><NewLeaseDuration>0</NewLeaseDuration>");
            String r = soap("GetExternalIPAddress", "");
            Matcher m = Pattern.compile("<NewExternalIPAddress>([^<]*)</NewExternalIPAddress>").matcher(r);
            return m.find() && !m.group(1).isEmpty() ? m.group(1) : null;
        }

        static void fechar(int porta) {
            fechar(porta, "TCP");
        }

        static void fechar(int porta, String proto) {
            try {
                if (controlUrl == null) descobrir();
                soap("DeletePortMapping", "<NewRemoteHost></NewRemoteHost><NewExternalPort>" + porta
                        + "</NewExternalPort><NewProtocol>" + proto + "</NewProtocol>");
            } catch (Exception ignored) {
            }
        }

        static boolean ipPrivadoOuCgnat(String ip) {
            try {
                String[] p = ip.split("\\.");
                int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]);
                return a == 10 || a == 192 && b == 168 || a == 172 && b >= 16 && b <= 31
                        || a == 100 && b >= 64 && b <= 127;
            } catch (Exception e) {
                return false;
            }
        }
    }

    /** Memória física total do PC em MB (0 se não der para saber). */
    private static long ramTotalMb() {
        try {
            java.lang.management.OperatingSystemMXBean os = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean)
                return ((com.sun.management.OperatingSystemMXBean) os).getTotalMemorySize() / (1024 * 1024);
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /** Metade da RAM do PC, entre 4 e 10 GB (modpacks grandes engasgam com menos). */
    private static int ramSugerida() {
        long total = ramTotalMb();
        if (total <= 0) return 6144;
        long v = Math.max(4096, Math.min(10240, total / 2));
        return (int) (v / 512 * 512);
    }

    // ------------------------------------------------ Redes virtuais (NordVPN Meshnet, Radmin, ZeroTier...)

    /** Nome amigável da rede virtual desse adaptador/IP, ou null se não for uma rede que amigos alcançam. */
    static String nomeRedeVirtual(String adaptador, String ip) {
        String n = adaptador == null ? "" : adaptador.toLowerCase(Locale.ROOT);
        int[] b = octetos(ip);
        if (b == null) return null;
        boolean faixa100 = b[0] == 100 && b[1] >= 64 && b[1] <= 127; // 100.64.0.0/10
        if (n.contains("nord") || n.contains("meshnet")) return faixa100 ? "NordVPN Meshnet" : null;
        if (n.contains("tailscale")) return "Tailscale";
        if (n.contains("zerotier")) return "ZeroTier";
        if (n.contains("radmin")) return "Radmin VPN";
        if (n.contains("hamachi")) return "Hamachi";
        if (b[0] == 26) return "Radmin VPN";
        if (b[0] == 25) return "Hamachi";
        if (faixa100) return "Rede virtual";
        return null;
    }

    static int[] octetos(String ip) {
        if (ip == null) return null;
        String[] p = ip.split("\\.");
        if (p.length != 4) return null;
        try {
            int[] r = new int[4];
            for (int i = 0; i < 4; i++) r[i] = Integer.parseInt(p[i]);
            return r;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Adaptador de VPN/rede virtual (não é a rede de casa). */
    static boolean adaptadorVirtual(NetworkInterface ni) {
        String n = (ni.getName() + " " + ni.getDisplayName()).toLowerCase(Locale.ROOT);
        for (String k : new String[]{"nord", "meshnet", "tailscale", "zerotier", "radmin", "hamachi", "wireguard",
                "wintun", "tap-windows", "openvpn", "tun", "wg", "vpn", "virtualbox", "vmware", "hyper-v", "vethernet"}) {
            if (n.contains(k)) return true;
        }
        return false;
    }

    /** {nome da rede, IP} de cada rede virtual ligada neste PC. */
    static List<String[]> redesVirtuais() {
        List<String[]> r = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String nomeAd = ni.getName() + " " + ni.getDisplayName();
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address)) continue;
                    String nome = nomeRedeVirtual(nomeAd, a.getHostAddress());
                    if (nome != null) r.add(new String[]{nome, a.getHostAddress()});
                }
            }
        } catch (Exception ignored) {
        }
        r.sort((x, y) -> Boolean.compare(!x[0].startsWith("NordVPN"), !y[0].startsWith("NordVPN")));
        return r;
    }

    static String textoRedesVirtuais(int porta) {
        List<String[]> rs = redesVirtuais();
        if (rs.isEmpty()) return "nenhuma ligada (NordVPN Meshnet, Radmin, ZeroTier, Tailscale...)";
        StringBuilder sb = new StringBuilder();
        for (String[] x : rs) {
            if (sb.length() > 0) sb.append("    |    ");
            sb.append(x[1]).append(':').append(porta).append(" (").append(x[0]).append(')');
        }
        return sb.toString();
    }

    private static String ipLan() {
        // Descobre a interface usada para sair para a internet (não envia pacotes).
        // Com VPN ligada (ex.: NordVPN) a "saída" é o adaptador da VPN; esse IP não serve para a rede de casa.
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(InetAddress.getByName("8.8.8.8"), 80);
            InetAddress a = s.getLocalAddress();
            NetworkInterface ni = a == null ? null : NetworkInterface.getByInetAddress(a);
            if (a instanceof Inet4Address && !a.isAnyLocalAddress() && a.isSiteLocalAddress()
                    && (ni == null || !adaptadorVirtual(ni))) return a.getHostAddress();
        } catch (Exception ignored) {
        }
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual() || adaptadorVirtual(ni)) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    // ------------------------------------------------ Parar / comandos

    private void parar() {
        final Process p = servidor;
        if (p == null) return;
        log("> stop");
        enviar("stop");
        // ainda carregando (ou travado na carga): não há mundo para salvar, então não precisa esperar muito
        final int espera = online ? 40 : 8;
        definirStatus(online ? "Parando e salvando o mundo..." : "Parando...");
        new Thread(() -> {
            try {
                if (!p.waitFor(espera, TimeUnit.SECONDS)) {
                    log("O servidor não respondeu ao stop; fechando à força.");
                    matarArvore(p);
                }
            } catch (InterruptedException ignored) {
            }
        }, "parar").start();
    }

    /** Fecha o servidor e qualquer processo filho dele (alguns carregadores abrem outro java por baixo). */
    static void matarArvore(Process p) {
        try {
            p.descendants().forEach(ProcessHandle::destroyForcibly);
        } catch (Exception ignored) {
        }
        p.destroyForcibly();
    }

    /** Fila de comandos para o servidor: escrever nunca trava a janela, mesmo se o servidor parou de ler. */
    private final java.util.concurrent.ExecutorService filaComandos =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "comandos");
                t.setDaemon(true);
                return t;
            });

    private void enviar(String comando) {
        Process p = servidor;
        if (p == null || !p.isAlive()) return;
        filaComandos.execute(() -> {
            if (!p.isAlive()) return;
            try {
                OutputStream os = p.getOutputStream();
                os.write((comando + "\n").getBytes(StandardCharsets.UTF_8));
                os.flush();
            } catch (IOException e) {
                log("Não consegui enviar o comando: " + e.getMessage());
            }
        });
    }

    private void enviarComando() {
        String t = comandoField.getText().trim();
        if (sugPopup != null) sugPopup.setVisible(false);
        aplicandoSugestao = true;
        comandoField.setText("");
        aplicandoSugestao = false;
        if (t.startsWith("/")) t = t.substring(1).trim();
        if (t.isEmpty()) return;
        guardarNoHistorico(t);
        if (servidor == null) {
            log("O servidor não está rodando.");
            return;
        }
        log("> " + t);
        enviar(t);
    }

    private void sair() {
        Process p = servidor;
        if (p != null && p.isAlive()) {
            int r = JOptionPane.showConfirmDialog(this,
                    "O servidor está rodando. Parar e sair?", "Sair", JOptionPane.YES_NO_OPTION);
            if (r != JOptionPane.YES_OPTION) return;
            enviar("stop");
            try {
                if (!p.waitFor(online ? 30 : 5, TimeUnit.SECONDS)) matarArvore(p);
            } catch (InterruptedException ignored) {
            }
        }
        dispose();
        System.exit(0);
    }

    // ------------------------------------------------ Aba Mapa e aba Salvar

    private static final String[] MODOS = {"survival", "creative", "adventure", "spectator"};
    private static final String[] DIFICULDADES = {"peaceful", "easy", "normal", "hard"};
    private static final File PERFIS_DIR =
            new File(System.getProperty("user.home"), ".servidor-minecraft" + File.separator + "perfis");

    private final JTabbedPane abas = new JTabbedPane();

    private final JRadioButton mapaManterRb = new JRadioButton(
            "Manter o mundo que já está no servidor (se não houver, cria um padrão)", true);
    private final JRadioButton mapaMeuRb = new JRadioButton(
            "Usar um mapa meu (do meu jogo, de uma pasta ou de um .zip)");
    private final JRadioButton mapaNovoRb = new JRadioButton("Criar um mundo novo");
    private final DefaultListModel<File> mundosModel = new DefaultListModel<>();
    private final JList<File> mundosList = new JList<>(mundosModel);
    private final JTextField mapaCaminhoField = new JTextField();
    private final JCheckBox soConfigChk = new JCheckBox(
            "Só usar as configurações desse mundo (preset dos mods, seed, datapacks) e gerar o terreno NOVO no servidor");
    private final JTextField mundoNomeField = new JTextField("world");
    private final JTextField seedField = new JTextField();
    private final JComboBox<String> tipoMundoBox =
            new JComboBox<>(new String[]{"Padrão", "Superplano", "Grandes biomas", "Amplificado"});
    private final JComboBox<String> modoJogoBox =
            new JComboBox<>(new String[]{"Sobrevivência", "Criativo", "Aventura", "Espectador"});
    private final JComboBox<String> dificuldadeBox =
            new JComboBox<>(new String[]{"Pacífico", "Fácil", "Normal", "Difícil"});
    private final JSpinner maxJogSpin = new JSpinner(new SpinnerNumberModel(10, 1, 200, 1));
    private final JTextField motdField = new JTextField("Meu servidor Minecraft");
    private final JCheckBox pvpChk = new JCheckBox("Permitir PvP (jogadores se atacarem)", true);
    private final JCheckBox aplicarRegrasChk = new JCheckBox(
            "Aplicar estas regras ao iniciar (o modo de jogo vale para todos que entrarem)", true);
    private volatile String gameDirDetectado;

    private final JButton perfilSalvarBtn = new JButton("Salvar alterações");
    private final JButton perfilCarregarBtn = new JButton("Carregar");
    private final JButton perfilIniciarBtn = new JButton("Carregar e iniciar");
    private final JButton perfilExcluirBtn = new JButton("Excluir");
    private final JCheckBox backupEncerrarChk =
            new JCheckBox("Fazer backup do mundo sempre que o servidor for parado", true);
    private final JSpinner backupMinSpin = new JSpinner(new SpinnerNumberModel(30, 5, 1440, 5));
    private final JCheckBox backupAgendadoChk = new JCheckBox("Fazer backup a cada", false);
    private final JCheckBox backupPularChk = new JCheckBox("Pular o backup agendado se ninguém jogou desde o último", true);
    private final JLabel backupProximoLbl = new JLabel(" ");
    private volatile boolean jogouDesdeBackup;
    private long proximoBackupMs;
    private final JSpinner backupManterSpin = new JSpinner(new SpinnerNumberModel(5, 1, 100, 1));
    private final JButton backupAgoraBtn = new JButton("Fazer backup agora");
    private final JButton backupRestaurarBtn = new JButton("Restaurar um backup...");
    private final JButton exportarBtn = new JButton("Salvar cópia do mundo (.zip)...");
    private final JButton backupPastaBtn = new JButton("Abrir pasta de backups");
    private javax.swing.Timer backupTimer;
    private volatile java.util.concurrent.CountDownLatch salvouLatch;
    private volatile boolean backupEmAndamento;

    /** O que fazer com o mundo na hora de iniciar o servidor. */
    private static class OpcoesMundo {
        String fonte = "manter"; // manter | meu | novo
        String caminho = "";
        boolean soConfig;
        String nome = "world";
        String seed = "";
        int tipoMundo;
        int modoJogo;
        int dificuldade = 2;
        int maxJogadores = 10;
        String motd = "";
        boolean pvp = true;
        boolean aplicarRegras = true;
    }

    private static class Cancelado extends IOException {
        private static final long serialVersionUID = 1L;

        Cancelado() {
            super("Início cancelado.");
        }
    }

    private static JComponent semBorda(JScrollPane sp) {
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getVerticalScrollBar().setUnitIncrement(16);
        return sp;
    }

    private static void linhaForm(JPanel p, int y, String rotulo, Component comp) {
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 6, 3, 6);
        c.gridy = y;
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridx = 0;
        p.add(new JLabel(rotulo), c);
        c.gridx = 1;
        c.weightx = 1;
        p.add(comp, c);
    }

    private JComponent montarAbaMapa() {
        ButtonGroup grupo = new ButtonGroup();
        grupo.add(mapaManterRb);
        grupo.add(mapaMeuRb);
        grupo.add(mapaNovoRb);

        JPanel fonte = new JPanel(new GridLayout(0, 1));
        fonte.setBorder(cartao("Qual mapa o servidor vai abrir?"));
        fonte.add(mapaManterRb);
        fonte.add(mapaMeuRb);
        fonte.add(mapaNovoRb);

        mundosList.setVisibleRowCount(5);
        mundosList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        mundosList.setCellRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foco) {
                super.getListCellRendererComponent(l, v, i, sel, foco);
                if (v instanceof File) {
                    File f = (File) v;
                    File inst = f.getParentFile() != null ? f.getParentFile().getParentFile() : null;
                    setText(f.getName() + "   ·   "
                            + new SimpleDateFormat("dd/MM/yyyy HH:mm").format(new Date(f.lastModified()))
                            + (inst != null ? "   ·   " + inst.getName() : ""));
                }
                return this;
            }
        });
        JScrollPane listaScroll = new JScrollPane(mundosList);
        listaScroll.setPreferredSize(new Dimension(300, 84));

        JButton pastaBtn = new JButton("Pasta...");
        JButton zipBtn = new JButton(".zip...");
        JButton atualizarBtn = new JButton("Atualizar lista");
        JPanel botoesMapa = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        botoesMapa.add(pastaBtn);
        botoesMapa.add(zipBtn);
        botoesMapa.add(atualizarBtn);

        JPanel meu = new JPanel(new GridBagLayout());
        meu.setBorder(cartao("Seus mapas (clique em um para usar)"));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 6, 3, 6);
        c.fill = GridBagConstraints.BOTH;
        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 2;
        c.weightx = 1;
        c.weighty = 1;
        meu.add(listaScroll, c);
        c.gridy = 1;
        c.gridwidth = 1;
        c.weightx = 0;
        c.weighty = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        meu.add(new JLabel("Escolhido:"), c);
        c.gridx = 1;
        c.weightx = 1;
        meu.add(mapaCaminhoField, c);
        c.gridx = 0;
        c.gridy = 2;
        c.gridwidth = 2;
        meu.add(botoesMapa, c);
        soConfigChk.setToolTipText("<html>Copia level.dat, datapacks e os dados dos mods (NPCs, quests), mas não o terreno "
                + "explorado.<br>O servidor gera os chunks do zero com as mesmas regras do mundo criado no jogo "
                + "(estruturas, NPCs).</html>");
        c.gridy = 3;
        meu.add(soConfigChk, c);

        JPanel novo = new JPanel(new GridBagLayout());
        novo.setBorder(cartao("Mundo novo (vale se escolher \"Criar um mundo novo\")"));
        seedField.setToolTipText("Deixe em branco para um mundo aleatório.");
        linhaForm(novo, 0, "Nome do mundo:", mundoNomeField);
        linhaForm(novo, 1, "Seed (opcional):", seedField);
        linhaForm(novo, 2, "Tipo de mundo:", tipoMundoBox);

        JPanel regras = new JPanel(new GridBagLayout());
        regras.setBorder(cartao("Regras do servidor"));
        linhaForm(regras, 0, "Modo de jogo:", modoJogoBox);
        linhaForm(regras, 1, "Dificuldade:", dificuldadeBox);
        linhaForm(regras, 2, "Máximo de jogadores:", maxJogSpin);
        linhaForm(regras, 3, "Mensagem do servidor (MOTD):", motdField);
        linhaForm(regras, 4, "", pvpChk);
        linhaForm(regras, 5, "", aplicarRegrasChk);

        JPanel pilha = new JPanel();
        pilha.setLayout(new BoxLayout(pilha, BoxLayout.Y_AXIS));
        pilha.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        JLabel dica = new JLabel("<html><div style='width:600px'>O mundo agora fica no <b>loadout</b>: na aba <b>Loadouts</b> você cria um "
                + "com um mapa seu ou com um mundo novo, e ele guarda versão, Forge, mods, estas regras e os backups.</div></html>");
        dica.setForeground(COR_SUAVE);
        JPanel cDica = new JPanel(new BorderLayout());
        cDica.setBorder(cartao(null));
        cDica.add(dica);
        pilha.add(cDica);
        pilha.add(regras);
        JPanel raiz = new JPanel(new BorderLayout());
        raiz.add(pilha, BorderLayout.NORTH);

        mundosList.addListSelectionListener(e -> {
            File f = mundosList.getSelectedValue();
            if (!e.getValueIsAdjusting() && f != null) {
                mapaCaminhoField.setText(f.getAbsolutePath());
                mapaMeuRb.setSelected(true);
            }
        });
        pastaBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(primeiraPastaSaves());
            fc.setDialogTitle("Escolha a pasta do mundo (a que tem o level.dat)");
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                mapaCaminhoField.setText(fc.getSelectedFile().getAbsolutePath());
                mapaMeuRb.setSelected(true);
            }
        });
        zipBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(primeiraPastaSaves());
            fc.setFileFilter(new FileNameExtensionFilter("Mapa compactado (.zip)", "zip"));
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                mapaCaminhoField.setText(fc.getSelectedFile().getAbsolutePath());
                mapaMeuRb.setSelected(true);
            }
        });
        atualizarBtn.addActionListener(e -> listarMundos());
        return raiz;
    }

    // ================================================================== Loadouts

    /** Loadout ativo (nome) ou null. Cada loadout = configuração + o próprio mundo + a própria pasta de backups. */
    private volatile String loadoutAtivo;
    private final DefaultListModel<String> loadoutsModel = new DefaultListModel<>();
    private final JList<String> loadoutsList = new JList<>(loadoutsModel);
    private final DefaultListModel<File> backupsModel = new DefaultListModel<>();
    private final JList<File> backupsList = new JList<>(backupsModel);
    private final JLabel loadoutChip = new Chip("Loadout: nenhum");
    private final JLabel backupsTitulo = new JLabel();

    private static File arquivoLoadout(String nome) {
        return new File(PERFIS_DIR, nome + ".properties");
    }

    private static String nomeSeguro(String n) {
        return n == null ? "" : n.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
    }

    private static Properties lerLoadout(String nome) {
        Properties p = new Properties();
        try (Reader r = new InputStreamReader(new FileInputStream(arquivoLoadout(nome)), StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException ignored) {
        }
        return p;
    }

    private void gravarLoadout(String nome, Properties p) throws IOException {
        PERFIS_DIR.mkdirs();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(arquivoLoadout(nome)), StandardCharsets.UTF_8)) {
            p.store(w, "Loadout " + nome);
        }
    }

    /** Pasta de backups: uma por loadout (ServidoresMinecraft/Backups/<loadout>); sem loadout, a do servidor. */
    private File pastaBackups(File dirServidor) {
        String l = loadoutAtivo;
        if (l != null) return pastaBackupsDoLoadout(l);
        return new File(dirServidor, "backups");
    }

    private File pastaBackupsDoLoadout(String nome) {
        String pasta = pastaField.getText().trim();
        File base = new File(pasta.isEmpty() ? pastaBase.getPath() : pasta);
        return new File(new File(base, "Backups"), nomeSeguro(nome));
    }

    private static File[] backupsEm(File pasta) {
        File[] fs = pasta.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".zip"));
        if (fs == null) return new File[0];
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return fs;
    }

    /** Nome da pasta do mundo do loadout ativo (ou o do server.properties sem loadout). */
    private String mundoAtivo(File dir) {
        if (loadoutAtivo != null) return sanitizarNome(mundoNomeField.getText());
        return nomeMundo(dir);
    }

    private void atualizarPerfis(String selecionar) {
        File[] fs = PERFIS_DIR.listFiles((d, n) -> n.endsWith(".properties"));
        loadoutsModel.clear();
        if (fs != null) {
            Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File f : fs) loadoutsModel.addElement(f.getName().substring(0, f.getName().length() - 11));
        }
        String alvo = selecionar != null ? selecionar : loadoutAtivo;
        if (alvo != null) loadoutsList.setSelectedValue(alvo, true);
        if (loadoutsList.getSelectedIndex() < 0 && !loadoutsModel.isEmpty()) loadoutsList.setSelectedIndex(0);
        atualizarListaBackups();
    }

    private void atualizarListaBackups() {
        String sel = loadoutsList.getSelectedValue();
        backupsModel.clear();
        if (sel == null) {
            backupsTitulo.setText("Escolha um loadout para ver os backups dele.");
            return;
        }
        File pasta = pastaBackupsDoLoadout(sel);
        for (File f : backupsEm(pasta)) backupsModel.addElement(f);
        backupsTitulo.setText("<html>Backups de <b>" + sel + "</b> · " + backupsModel.size() + " salvo(s) · "
                + "<font color='#8b96a5'>" + pasta.getAbsolutePath() + "</font></html>");
    }

    /** Carrega um loadout na tela (versão, Forge, mods, mundo, regras...) e deixa ele ativo. */
    private boolean carregarLoadout(String nome) {
        if (nome == null) return false;
        if (!arquivoLoadout(nome).isFile()) {
            JOptionPane.showMessageDialog(this, "Esse loadout não existe mais.");
            atualizarPerfis(null);
            return false;
        }
        Properties p = lerLoadout(nome);
        aplicarConfig(p);
        if (p.getProperty("mapa.nome", "").isBlank()) mundoNomeField.setText(sanitizarNome(nome));
        loadoutAtivo = nome;
        loadoutChip.setText("Loadout: " + nome);
        listarMundos();
        loadoutsList.repaint();
        atualizarListaBackups();
        salvarConfig();
        log("Loadout \"" + nome + "\" carregado (mundo \"" + sanitizarNome(mundoNomeField.getText()) + "\").");
        return true;
    }

    /** Grava a tela atual no loadout ativo (roda ao iniciar o servidor, para ficar sempre em dia). */
    private void salvarLoadoutAtivo() {
        String l = loadoutAtivo;
        if (l == null) return;
        try {
            Properties p = coletarConfig();
            p.setProperty("loadout.ultimo", String.valueOf(System.currentTimeMillis()));
            gravarLoadout(l, p);
            loadoutsList.repaint();
        } catch (IOException e) {
            log("Não consegui salvar o loadout: " + e.getMessage());
        }
    }

    private JComponent montarAbaSalvar() {
        // ---- lista de loadouts
        loadoutsList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        loadoutsList.setCellRenderer(new CartaoLoadout());
        loadoutsList.setOpaque(false);
        loadoutsList.setBackground(COR_CARTAO);
        loadoutsList.setVisibleRowCount(4);
        JScrollPane lsp = new JScrollPane(loadoutsList);
        lsp.setBorder(BorderFactory.createLineBorder(COR_BORDA));
        lsp.getViewport().setBackground(new Color(0x151A21));
        lsp.setPreferredSize(new Dimension(300, 210));
        lsp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        JLabel vazio = new JLabel("<html><div style='width:560px'>Nenhum loadout ainda. Clique em <b>Novo loadout</b> para criar o primeiro: "
                + "escolha um mapa seu ou crie um mundo novo, e ele fica salvo aqui com a versão, o Forge e os mods.</div></html>");
        vazio.setForeground(COR_SUAVE);

        JButton jogar = new Botao("Jogar", BRASA, Icone.PLAY);
        JButton novo = new JButton("Novo loadout...");
        JButton carregar = perfilCarregarBtn;
        JButton salvarAlt = perfilSalvarBtn;
        JButton excluir = perfilExcluirBtn;
        jogar.setToolTipText("Carrega este loadout e inicia o servidor");
        salvarAlt.setToolTipText("Guarda neste loadout o que está na tela agora (versão, Forge, mods, regras...)");
        JPanel lb = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        lb.add(jogar);
        lb.add(novo);
        lb.add(carregar);
        lb.add(salvarAlt);
        lb.add(excluir);
        JButton pacoteBtn = new JButton("Pacote pros amigos...");
        pacoteBtn.setToolTipText("Gera um .zip com os mods certos, o instalador e o passo a passo para seus amigos entrarem");
        pacoteBtn.addActionListener(e -> abrirPacoteAmigos());
        lb.add(pacoteBtn);
        JButton importarBtn = new JButton("Importar modpack...");
        importarBtn.setToolTipText("Abre um modpack .mrpack (Modrinth) ou .zip (CurseForge / Server Pack) e prepara o servidor");
        importarBtn.addActionListener(e -> importarModpack());
        lb.add(importarBtn);
        perfilIniciarBtn.setVisible(false);

        JPanel cartaoLoadouts = new JPanel(new BorderLayout(0, 10));
        cartaoLoadouts.setBorder(cartao("Seus loadouts (mundo + versão + Forge + mods, prontos para jogar)"));
        cartaoLoadouts.add(vazio, BorderLayout.NORTH);
        cartaoLoadouts.add(lsp, BorderLayout.CENTER);
        cartaoLoadouts.add(lb, BorderLayout.SOUTH);

        // ---- backups do loadout
        backupsList.setVisibleRowCount(5);
        backupsList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        backupsList.setCellRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foco) {
                super.getListCellRendererComponent(l, v, i, sel, foco);
                File f = (File) v;
                String tipo = f.getName().contains("-antes-") ? "   (guardado antes de trocar/restaurar)" : "";
                setText("  " + new SimpleDateFormat("dd/MM/yyyy  HH:mm").format(new Date(f.lastModified()))
                        + "    ·    " + Math.max(1, f.length() / 1024 / 1024) + " MB" + tipo);
                setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
                return this;
            }
        });
        JScrollPane bsp = new JScrollPane(backupsList);
        bsp.setBorder(BorderFactory.createLineBorder(COR_BORDA));
        bsp.setPreferredSize(new Dimension(300, 140));
        backupsTitulo.setForeground(COR_TEXTO);
        backupRestaurarBtn.setText("Restaurar o backup escolhido");
        JPanel bb = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bb.add(backupAgoraBtn);
        bb.add(backupRestaurarBtn);
        bb.add(backupPastaBtn);
        bb.add(exportarBtn);

        JPanel opc = new JPanel(new GridBagLayout());
        GridBagConstraints b = new GridBagConstraints();
        b.insets = new Insets(3, 0, 3, 6);
        b.gridx = 0;
        b.gridy = 0;
        b.gridwidth = 2;
        b.anchor = GridBagConstraints.WEST;
        backupEncerrarChk.setText("Fazer backup automático quando o servidor for parado (fim da jogatina)");
        opc.add(backupEncerrarChk, b);
        JPanel agendado = new JPanel();
        agendado.setLayout(new BoxLayout(agendado, BoxLayout.X_AXIS));
        agendado.setOpaque(false);
        agendado.add(backupAgendadoChk);
        agendado.add(Box.createHorizontalStrut(6));
        ((JSpinner.DefaultEditor) backupMinSpin.getEditor()).getTextField().setColumns(4);
        backupMinSpin.setMaximumSize(backupMinSpin.getPreferredSize());
        agendado.add(backupMinSpin);
        agendado.add(Box.createHorizontalStrut(6));
        agendado.add(new JLabel("minutos enquanto o servidor estiver rodando"));
        b.gridy = 1;
        opc.add(agendado, b);
        b.insets = new Insets(3, 0, 3, 6);
        b.gridy = 2;
        opc.add(backupPularChk, b);
        JPanel manterLinha = new JPanel();
        manterLinha.setLayout(new BoxLayout(manterLinha, BoxLayout.X_AXIS));
        manterLinha.setOpaque(false);
        manterLinha.add(new JLabel("Guardar só os últimos"));
        manterLinha.add(Box.createHorizontalStrut(6));
        ((JSpinner.DefaultEditor) backupManterSpin.getEditor()).getTextField().setColumns(3);
        backupManterSpin.setMaximumSize(backupManterSpin.getPreferredSize());
        manterLinha.add(backupManterSpin);
        manterLinha.add(Box.createHorizontalStrut(6));
        manterLinha.add(new JLabel("backups automáticos (os mais antigos são apagados sozinhos)"));
        b.gridy = 3;
        opc.add(manterLinha, b);
        b.gridy = 4;
        b.insets = new Insets(6, 0, 3, 6);
        backupProximoLbl.setForeground(COR_SUAVE);
        opc.add(backupProximoLbl, b);
        backupAgendadoChk.addActionListener(e -> reprogramarBackup());
        backupMinSpin.addChangeListener(e -> reprogramarBackup());
        atualizarProximoBackup();

        JPanel cartaoBackups = new JPanel(new BorderLayout(0, 8));
        cartaoBackups.setBorder(cartao("Backups do loadout"));
        cartaoBackups.add(backupsTitulo, BorderLayout.NORTH);
        cartaoBackups.add(bsp, BorderLayout.CENTER);
        JPanel sulB = new JPanel(new BorderLayout(0, 8));
        sulB.add(bb, BorderLayout.NORTH);
        JPanel opcEsq = new JPanel(new BorderLayout());
        opcEsq.setOpaque(false);
        opcEsq.add(opc, BorderLayout.WEST);
        sulB.add(opcEsq, BorderLayout.CENTER);
        cartaoBackups.add(sulB, BorderLayout.SOUTH);

        JPanel pilha = new JPanel();
        pilha.setLayout(new BoxLayout(pilha, BoxLayout.Y_AXIS));
        pilha.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        pilha.add(cartaoLoadouts);
        pilha.add(cartaoBackups);
        JPanel raiz = new JPanel(new BorderLayout());
        raiz.add(pilha, BorderLayout.NORTH);

        // ---- ações
        loadoutsModel.addListDataListener(new javax.swing.event.ListDataListener() {
            public void intervalAdded(javax.swing.event.ListDataEvent e) {
                vazio.setVisible(loadoutsModel.isEmpty());
            }

            public void intervalRemoved(javax.swing.event.ListDataEvent e) {
                vazio.setVisible(loadoutsModel.isEmpty());
            }

            public void contentsChanged(javax.swing.event.ListDataEvent e) {
                vazio.setVisible(loadoutsModel.isEmpty());
            }
        });
        loadoutsList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) atualizarListaBackups();
        });
        loadoutsList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && servidor == null) carregarLoadout(loadoutsList.getSelectedValue());
            }
        });
        jogar.addActionListener(e -> {
            if (servidor != null) {
                toast("O servidor já está rodando.", AMARELO);
                return;
            }
            if (carregarLoadout(loadoutsList.getSelectedValue())) iniciar();
        });
        novo.addActionListener(e -> novoLoadout());
        carregar.addActionListener(e -> {
            if (carregarLoadout(loadoutsList.getSelectedValue())) {
                toast("Loadout \"" + loadoutAtivo + "\" carregado. É só clicar em Iniciar.", VERDE);
            }
        });
        salvarAlt.addActionListener(e -> {
            String sel = loadoutsList.getSelectedValue();
            if (sel == null) return;
            if (!sel.equals(loadoutAtivo)) {
                JOptionPane.showMessageDialog(this, "Carregue esse loadout primeiro, mude o que quiser nas abas "
                        + "Servidor e Regras e depois clique em Salvar alterações.");
                return;
            }
            salvarLoadoutAtivo();
            toast("Loadout \"" + sel + "\" atualizado.", VERDE);
        });
        excluir.addActionListener(e -> {
            String sel = loadoutsList.getSelectedValue();
            if (sel == null) return;
            if (JOptionPane.showConfirmDialog(this, "Excluir o loadout \"" + sel + "\"?\n\n"
                            + "O mundo e os backups NÃO são apagados (ficam nas pastas do servidor e de backups).",
                    "Excluir loadout", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
            arquivoLoadout(sel).delete();
            if (sel.equals(loadoutAtivo)) {
                loadoutAtivo = null;
                loadoutChip.setText("Loadout: nenhum");
            }
            atualizarPerfis(null);
            log("Loadout \"" + sel + "\" excluído.");
        });

        backupAgoraBtn.addActionListener(e -> {
            String sel = loadoutsList.getSelectedValue();
            if (sel != null && !sel.equals(loadoutAtivo) && servidor == null) carregarLoadout(sel);
            executarBackup(null, true);
        });
        backupRestaurarBtn.addActionListener(e -> restaurarBackup());
        exportarBtn.addActionListener(e -> {
            File dir = dirServidorAtual();
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle("Salvar uma cópia do mundo");
            fc.setSelectedFile(new File((dir != null ? mundoAtivo(dir) : "mundo") + ".zip"));
            if (fc.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
                File f = fc.getSelectedFile();
                if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".zip")) f = new File(f.getPath() + ".zip");
                executarBackup(f, false);
            }
        });
        backupPastaBtn.addActionListener(e -> {
            String sel = loadoutsList.getSelectedValue();
            File pasta;
            if (sel != null) {
                pasta = pastaBackupsDoLoadout(sel);
            } else {
                File dir = dirServidorAtual();
                if (dir == null) {
                    JOptionPane.showMessageDialog(this, "Crie um loadout ou inicie o servidor uma vez primeiro.");
                    return;
                }
                pasta = new File(dir, "backups");
            }
            try {
                pasta.mkdirs();
                Desktop.getDesktop().open(pasta);
            } catch (Exception ex) {
                log("Não consegui abrir " + pasta + ": " + ex.getMessage());
            }
        });
        return raiz;
    }

    /** Volta o mundo do loadout para o backup escolhido (guarda o atual antes). */
    private void restaurarBackup() {
        if (servidor != null) {
            toast("Pare o servidor antes de restaurar.", AMARELO);
            return;
        }
        String sel = loadoutsList.getSelectedValue();
        File zip = backupsList.getSelectedValue();
        if (sel == null || zip == null) {
            JOptionPane.showMessageDialog(this, "Escolha o loadout e, na lista de backups, o backup que quer recuperar.");
            return;
        }
        if (!sel.equals(loadoutAtivo) && !carregarLoadout(sel)) return;
        final File dir = dirServidorAtual();
        if (dir == null) {
            JOptionPane.showMessageDialog(this, "Esse loadout ainda não tem servidor criado. Jogue uma vez antes.");
            return;
        }
        final String mundo = mundoAtivo(dir);
        String quando = new SimpleDateFormat("dd/MM/yyyy HH:mm").format(new Date(zip.lastModified()));
        if (JOptionPane.showConfirmDialog(this, "Voltar o mundo \"" + mundo + "\" do loadout \"" + sel
                        + "\" para o backup de " + quando + "?\n\nO mundo atual é guardado num backup antes.",
                "Restaurar backup", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        backupRestaurarBtn.setEnabled(false);
        new Thread(() -> {
            try {
                File atual = new File(dir, mundo);
                if (new File(atual, "level.dat").isFile()) {
                    File antes = new File(pastaBackups(dir), mundo + "-antes-restaurar-" + carimbo() + ".zip");
                    antes.getParentFile().mkdirs();
                    log("Guardando o mundo atual em: " + antes);
                    zipPasta(atual, antes);
                    apagarPasta(atual);
                }
                File temp = Files.createTempDirectory("restaurar-mundo").toFile();
                try {
                    descompactar(zip, temp);
                    File achado = acharLevelDat(temp);
                    if (achado == null) throw new IOException("Esse backup não tem um mundo (level.dat).");
                    copiarPasta(achado, atual);
                } finally {
                    apagarPasta(temp);
                }
                log("Mundo restaurado a partir de " + zip.getName() + ".");
                SwingUtilities.invokeLater(() -> {
                    toast("Mundo restaurado! É só jogar.", VERDE);
                    atualizarListaBackups();
                });
            } catch (Exception ex) {
                log("Falha ao restaurar: " + ex.getMessage());
                SwingUtilities.invokeLater(() -> toast("Falha ao restaurar. Veja o console.", VERMELHO));
            } finally {
                SwingUtilities.invokeLater(() -> backupRestaurarBtn.setEnabled(servidor == null));
            }
        }, "restaurar").start();
    }

    /** Janela "Novo loadout": nome + mundo (novo ou um mapa seu). Usa a versão/Forge/mods da aba Servidor. */
    private void novoLoadout() {
        if (servidor != null) {
            toast("Pare o servidor para criar um loadout.", AMARELO);
            return;
        }
        listarMundos();
        JDialog dlg = new JDialog(this, "Novo loadout", true);
        JPanel raiz = new JPanel(new BorderLayout());
        raiz.setBackground(COR_FUNDO);
        JPanel cab = new Cabecalho();
        cab.setLayout(new BorderLayout(12, 0));
        cab.setBorder(BorderFactory.createEmptyBorder(14, 18, 14, 18));
        cab.add(new JLabel(new ImageIcon(iconeApp(38))), BorderLayout.WEST);
        JLabel t = new JLabel("<html><b style='font-size:15px'>Novo loadout</b><br><font color='#8b96a5'>"
                + "Um mundo com a versão, o Forge e os mods, salvo para jogar com um clique.</font></html>");
        t.setForeground(Color.WHITE);
        cab.add(t, BorderLayout.CENTER);
        raiz.add(cab, BorderLayout.NORTH);

        JTextField nome = new JTextField();
        nome.putClientProperty("JTextField.placeholderText", "Ex.: DeceasedCraft com a galera");
        JRadioButton rbNovo = new JRadioButton("Criar um mundo novo (gerado com os mods)", true);
        JRadioButton rbMeu = new JRadioButton("Usar um mapa meu (do jogo, de uma pasta ou de um .zip)");
        ButtonGroup g = new ButtonGroup();
        g.add(rbNovo);
        g.add(rbMeu);
        JTextField seed = new JTextField();
        seed.putClientProperty("JTextField.placeholderText", "Seed (opcional)");
        JComboBox<String> tipo = new JComboBox<>(new String[]{"Padrão", "Superplano", "Grandes biomas", "Amplificado"});
        JList<File> mapas = new JList<>(mundosModel);
        mapas.setCellRenderer(mundosList.getCellRenderer());
        mapas.setVisibleRowCount(6);
        JTextField caminho = new JTextField();
        caminho.setEditable(false);
        JCheckBox soConfig = new JCheckBox("Só as configurações do mapa (gera terreno novo, com estruturas e NPCs)");
        JButton pasta = new JButton("Pasta...");
        JButton zip = new JButton(".zip...");

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(cartao(null));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 1;
        c.gridwidth = 3;
        JLabel ln = new JLabel("Nome do loadout");
        ln.setFont(fonteBase().deriveFont(Font.BOLD));
        form.add(ln, c);
        c.gridy++;
        form.add(nome, c);
        c.gridy++;
        JLabel lm = new JLabel("Mundo");
        lm.setFont(fonteBase().deriveFont(Font.BOLD));
        lm.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        form.add(lm, c);
        c.gridy++;
        form.add(rbNovo, c);
        c.gridy++;
        c.gridwidth = 1;
        c.gridx = 0;
        JPanel novoP = new JPanel(new GridLayout(1, 2, 8, 0));
        novoP.setBorder(BorderFactory.createEmptyBorder(0, 24, 0, 0));
        novoP.add(seed);
        novoP.add(tipo);
        c.gridwidth = 3;
        form.add(novoP, c);
        c.gridy++;
        form.add(rbMeu, c);
        c.gridy++;
        JScrollPane msp = new JScrollPane(mapas);
        msp.setBorder(BorderFactory.createLineBorder(COR_BORDA));
        JPanel meuP = new JPanel(new BorderLayout(0, 6));
        meuP.setBorder(BorderFactory.createEmptyBorder(0, 24, 0, 0));
        meuP.add(msp, BorderLayout.CENTER);
        JPanel cam = new JPanel(new BorderLayout(6, 0));
        cam.add(caminho, BorderLayout.CENTER);
        JPanel pb = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        pb.add(pasta);
        pb.add(zip);
        cam.add(pb, BorderLayout.EAST);
        JPanel sulM = new JPanel(new GridLayout(2, 1, 0, 4));
        sulM.add(cam);
        sulM.add(soConfig);
        meuP.add(sulM, BorderLayout.SOUTH);
        c.weighty = 1;
        c.fill = GridBagConstraints.BOTH;
        form.add(meuP, c);
        c.weighty = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridy++;
        String ver = String.valueOf(versaoBox.getEditor().getItem()).trim();
        boolean forge = tipo() != 0;
        int nMods = forge ? contarMods(new File(modsField.getText().trim())) : 0;
        JLabel resumo = new JLabel("<html><font color='#8b96a5'>Vai usar: </font><b>Minecraft "
                + (ver.isEmpty() ? "(escolha na aba Servidor)" : ver) + (forge ? " + " + NOMES_CARREGADOR[tipo()] + " "
                + (forgeField.getText().isBlank() ? "(recomendado)" : forgeField.getText().trim()) : " (sem mods)")
                + "</b>" + (forge && nMods >= 0 ? "<font color='#8b96a5'> · " + nMods + " mods</font>" : "")
                + "<br><font color='#8b96a5'>Para mudar, ajuste a aba Servidor (ou use Escolher Minecraft aberto) "
                + "antes de criar.</font></html>");
        resumo.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        form.add(resumo, c);

        JPanel corpo = new JPanel(new BorderLayout());
        corpo.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        corpo.add(form, BorderLayout.CENTER);
        raiz.add(corpo, BorderLayout.CENTER);
        transparente(form);

        JButton cancelar = new JButton("Cancelar");
        JButton criar = new JButton("Criar loadout");
        JButton criarJogar = new Botao("Criar e jogar", BRASA, Icone.PLAY);
        JPanel rod = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        rod.setBackground(COR_CARTAO);
        rod.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, COR_BORDA),
                BorderFactory.createEmptyBorder(12, 16, 12, 16)));
        rod.add(cancelar);
        rod.add(criar);
        rod.add(criarJogar);
        raiz.add(rod, BorderLayout.SOUTH);

        Runnable atualizarHab = () -> {
            boolean meu = rbMeu.isSelected();
            mapas.setEnabled(meu);
            pasta.setEnabled(meu);
            zip.setEnabled(meu);
            soConfig.setEnabled(meu);
            seed.setEnabled(!meu);
            tipo.setEnabled(!meu);
        };
        rbNovo.addActionListener(e -> atualizarHab.run());
        rbMeu.addActionListener(e -> atualizarHab.run());
        atualizarHab.run();
        mapas.addListSelectionListener(e -> {
            if (mapas.getSelectedValue() != null) {
                caminho.setText(mapas.getSelectedValue().getAbsolutePath());
                if (nome.getText().isBlank()) nome.setText(mapas.getSelectedValue().getName());
            }
        });
        pasta.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(primeiraPastaSaves());
            fc.setDialogTitle("Escolha a pasta do mundo (a que tem o level.dat)");
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showOpenDialog(dlg) == JFileChooser.APPROVE_OPTION) {
                caminho.setText(fc.getSelectedFile().getAbsolutePath());
                mapas.clearSelection();
            }
        });
        zip.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(primeiraPastaSaves());
            fc.setFileFilter(new FileNameExtensionFilter("Mapa compactado (.zip)", "zip"));
            if (fc.showOpenDialog(dlg) == JFileChooser.APPROVE_OPTION) {
                caminho.setText(fc.getSelectedFile().getAbsolutePath());
                mapas.clearSelection();
            }
        });
        cancelar.addActionListener(e -> dlg.dispose());
        final boolean[] jogarDepois = {false};
        java.awt.event.ActionListener criarAcao = e -> {
            String n = nomeSeguro(nome.getText());
            if (n.isEmpty()) {
                JOptionPane.showMessageDialog(dlg, "Dê um nome para o loadout.");
                return;
            }
            if (arquivoLoadout(n).isFile()) {
                JOptionPane.showMessageDialog(dlg, "Já existe um loadout com esse nome.");
                return;
            }
            if (rbMeu.isSelected() && caminho.getText().isBlank()) {
                JOptionPane.showMessageDialog(dlg, "Escolha o mapa na lista ou pelos botões Pasta... / .zip...");
                return;
            }
            if (String.valueOf(versaoBox.getEditor().getItem()).trim().isEmpty()) {
                JOptionPane.showMessageDialog(dlg, "Escolha a versão do Minecraft na aba Servidor primeiro.");
                return;
            }
            // as escolhas do mundo vão para os campos que o início do servidor já usa
            String mundo = sanitizarNome(n);
            mundoNomeField.setText(mundo);
            if (rbMeu.isSelected()) {
                mapaMeuRb.setSelected(true);
                mapaCaminhoField.setText(caminho.getText());
                soConfigChk.setSelected(soConfig.isSelected());
            } else {
                mapaNovoRb.setSelected(true);
                seedField.setText(seed.getText().trim());
                tipoMundoBox.setSelectedIndex(tipo.getSelectedIndex());
            }
            loadoutAtivo = n;
            loadoutChip.setText("Loadout: " + n);
            try {
                Properties p = coletarConfig();
                p.setProperty("loadout.criado", String.valueOf(System.currentTimeMillis()));
                gravarLoadout(n, p);
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(dlg, "Não consegui salvar o loadout: " + ex.getMessage());
                return;
            }
            salvarConfig();
            atualizarPerfis(n);
            log("Loadout \"" + n + "\" criado (" + (rbMeu.isSelected() ? "mapa " + caminho.getText()
                    : "mundo novo") + "). O mundo é preparado na primeira vez que você jogar.");
            jogarDepois[0] = ((JButton) e.getSource()) == criarJogar;
            dlg.dispose();
        };
        criar.addActionListener(criarAcao);
        criarJogar.addActionListener(criarAcao);
        dlg.setContentPane(raiz);
        dlg.setSize(640, 640);
        dlg.setLocationRelativeTo(this);
        dlg.setVisible(true);
        if (jogarDepois[0]) iniciar();
        else if (loadoutAtivo != null) toast("Loadout criado! Clique em Jogar quando quiser.", VERDE);
    }

    /** Cartão de um loadout na lista. */
    class CartaoLoadout extends JPanel implements ListCellRenderer<String> {
        private static final long serialVersionUID = 1L;
        private final JLabel nome = new JLabel();
        private final JLabel det = new JLabel();
        private final JLabel extra = new JLabel();
        private final JLabel ativo = new JLabel("ATIVO");
        private boolean sel;
        private boolean eAtivo;

        CartaoLoadout() {
            super(new BorderLayout(12, 0));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
            add(new JLabel(new ImageIcon(iconeApp(36))), BorderLayout.WEST);
            JPanel t = new JPanel(new GridLayout(3, 1, 0, 1));
            t.setOpaque(false);
            nome.setFont(fonteBase().deriveFont(Font.BOLD, 14.5f));
            nome.setForeground(Color.WHITE);
            det.setForeground(new Color(0xC9D1D9));
            extra.setForeground(COR_SUAVE);
            extra.setFont(fonteBase().deriveFont(11.5f));
            t.add(nome);
            t.add(det);
            t.add(extra);
            add(t, BorderLayout.CENTER);
            ativo.setFont(fonteBase().deriveFont(Font.BOLD, 11f));
            ativo.setForeground(BRASA_CLARA);
            add(ativo, BorderLayout.EAST);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(200, super.getPreferredSize().height);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends String> l, String n, int i, boolean s, boolean f) {
            sel = s;
            eAtivo = n.equals(loadoutAtivo);
            ativo.setVisible(eAtivo);
            Properties p = lerLoadout(n);
            nome.setText(n);
            boolean forge = "forge".equals(p.getProperty("tipo", "forge"));
            String fonte = p.getProperty("mapa.fonte", "manter");
            String mundo = p.getProperty("mapa.nome", sanitizarNome(n));
            det.setText("Minecraft " + p.getProperty("versao", "?") + " " + rotuloTipo(p)
                    + ("true".equals(p.getProperty("bedrock")) && !forge ? " + Bedrock" : "")
                    + "   ·   mundo: " + mundo + (fonte.equals("novo") ? " (será criado)"
                    : fonte.equals("meu") ? " (será importado)" : ""));
            int nb = backupsEm(pastaBackupsDoLoadout(n)).length;
            String ult = p.getProperty("loadout.ultimo");
            extra.setText((ult != null ? "Último jogo: " + new SimpleDateFormat("dd/MM/yyyy HH:mm")
                    .format(new Date(Long.parseLong(ult))) : "Ainda não jogado") + "   ·   " + nb + " backup(s)");
            return this;
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(sel ? new Color(0x2E1A0E) : COR_CARTAO);
            g.fillRoundRect(4, 3, getWidth() - 8, getHeight() - 6, 14, 14);
            g.setStroke(new BasicStroke(sel ? 2f : 1f));
            g.setColor(sel ? BRASA_CLARA : eAtivo ? new Color(0x7C3A12) : COR_BORDA);
            g.drawRoundRect(4, 3, getWidth() - 9, getHeight() - 7, 14, 14);
            g.dispose();
        }
    }

    // ---- lista de mapas do jogo

    private File primeiraPastaSaves() {
        return mundosModel.isEmpty() || mundosModel.get(0).getParentFile() == null
                ? new File(System.getProperty("user.home"))
                : mundosModel.get(0).getParentFile();
    }

    private void listarMundos() {
        Set<File> pastas = new LinkedHashSet<>();
        String gd = gameDirDetectado;
        if (gd != null) pastas.add(new File(gd, "saves"));
        File modsPai = new File(modsField.getText().trim()).getParentFile();
        if (modsPai != null) pastas.add(new File(modsPai, "saves"));
        File padraoPai = new File(pastaModsPadrao()).getParentFile();
        if (padraoPai != null) pastas.add(new File(padraoPai, "saves"));
        File instancias = new File(System.getProperty("user.home"),
                "curseforge" + File.separator + "minecraft" + File.separator + "Instances");
        File[] insts = instancias.listFiles(File::isDirectory);
        if (insts != null) {
            for (File i : insts) pastas.add(new File(i, "saves"));
        }
        List<File> mundos = new ArrayList<>();
        for (File s : pastas) {
            File[] fs = s.listFiles(f -> f.isDirectory() && new File(f, "level.dat").isFile());
            if (fs != null) mundos.addAll(Arrays.asList(fs));
        }
        mundos.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        mundosModel.clear();
        for (File m : mundos) mundosModel.addElement(m);
    }

    // ---- ler as escolhas da aba Mapa

    private OpcoesMundo lerMundo() {
        OpcoesMundo o = new OpcoesMundo();
        o.fonte = mapaMeuRb.isSelected() ? "meu" : mapaNovoRb.isSelected() ? "novo" : "manter";
        o.caminho = mapaCaminhoField.getText().trim().replace("\"", "");
        o.soConfig = soConfigChk.isSelected();
        o.nome = sanitizarNome(mundoNomeField.getText());
        o.seed = seedField.getText().trim();
        o.tipoMundo = Math.max(0, tipoMundoBox.getSelectedIndex());
        o.modoJogo = Math.max(0, modoJogoBox.getSelectedIndex());
        o.dificuldade = Math.max(0, dificuldadeBox.getSelectedIndex());
        o.maxJogadores = (Integer) maxJogSpin.getValue();
        o.motd = motdField.getText().trim();
        o.pvp = pvpChk.isSelected();
        o.aplicarRegras = aplicarRegrasChk.isSelected();
        if (o.fonte.equals("meu") && o.caminho.isEmpty()) {
            abas.setSelectedIndex(5);
            JOptionPane.showMessageDialog(this,
                    "Esse loadout não tem mapa escolhido. Crie um loadout novo na aba Loadouts.");
            return null;
        }
        return o;
    }

    // ---- aplicar o mapa e as regras na pasta do servidor (roda na hora de iniciar)

    private void aplicarMundo(File dir, String mc, OpcoesMundo o) throws Exception {
        Map<String, String> props = new LinkedHashMap<>();
        if (o.fonte.equals("meu")) {
            String nome = importarMundo(dir, new File(o.caminho), o.soConfig,
                    loadoutAtivo != null ? sanitizarNome(o.nome) : null);
            props.put("level-name", nome);
            log("Mapa \"" + nome + "\" colocado no servidor. Nas próximas vezes ele continua de onde parou.");
        } else if (o.fonte.equals("novo")) {
            String nome = sanitizarNome(o.nome);
            File destino = new File(dir, nome);
            if (destino.exists()) substituirMundo(dir, destino, nome);
            props.put("level-name", nome);
            props.put("level-seed", o.seed);
            props.put("level-type", tipoMundoValor(mc, o.tipoMundo));
            log("Mundo novo \"" + nome + "\" será criado ao iniciar"
                    + (o.seed.isEmpty() ? "." : " (seed " + o.seed + ")."));
        }
        if (o.fonte.equals("manter") && loadoutAtivo != null) {
            props.put("level-name", sanitizarNome(o.nome));
            log("Loadout \"" + loadoutAtivo + "\": abrindo o mundo \"" + sanitizarNome(o.nome) + "\".");
        }
        if (o.aplicarRegras) {
            props.put("gamemode", MODOS[Math.min(o.modoJogo, MODOS.length - 1)]);
            props.put("force-gamemode", "true");
            props.put("difficulty", DIFICULDADES[Math.min(o.dificuldade, DIFICULDADES.length - 1)]);
            props.put("max-players", String.valueOf(o.maxJogadores));
            props.put("motd", o.motd);
            props.put("pvp", String.valueOf(o.pvp));
        }
        if (!props.isEmpty()) atualizarProps(dir, props);
        if (!o.fonte.equals("manter")) {
            // Depois de aplicar uma vez, o servidor segue com esse mundo (não importa de novo).
            SwingUtilities.invokeLater(() -> {
                mapaManterRb.setSelected(true);
                salvarLoadoutAtivo();
            });
        }
    }

    private String importarMundo(File dir, File origem, boolean soConfig, String nomeForcado) throws Exception {
        if (!origem.exists()) throw new IOException("O mapa escolhido não existe: " + origem);
        File temp = null;
        try {
            File mundo;
            String nome;
            if (origem.isFile()) {
                if (!origem.getName().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    throw new IOException("Escolha uma pasta de mundo ou um arquivo .zip.");
                }
                temp = Files.createTempDirectory("mundo-minecraft").toFile();
                log("Descompactando " + origem.getName() + "...");
                descompactar(origem, temp);
                mundo = acharLevelDat(temp);
                if (mundo == null) throw new IOException("Não achei um mundo (level.dat) dentro do .zip.");
                String base = origem.getName().substring(0, origem.getName().length() - 4);
                nome = mundo.equals(temp) ? base : mundo.getName();
            } else {
                mundo = acharLevelDat(origem);
                if (mundo == null) {
                    throw new IOException("Essa pasta não parece um mundo do Minecraft (não tem level.dat): " + origem);
                }
                nome = mundo.getName();
            }
            nome = sanitizarNome(nomeForcado != null ? nomeForcado : nome);
            File destino = new File(dir, nome);
            if (destino.getCanonicalFile().equals(mundo.getCanonicalFile())) return nome;
            if (destino.exists()) substituirMundo(dir, destino, nome);
            if (soConfig) {
                log("Copiando só as configurações do mundo (o terreno será gerado de novo no servidor)...");
                copiarPastaExceto(mundo, destino, new HashSet<>(Arrays.asList("region", "entities", "poi", "DIM-1",
                        "DIM1", "dimensions", "playerdata", "stats", "advancements", "session.lock")));
            } else {
                log("Copiando o mapa para o servidor...");
                copiarPasta(mundo, destino);
            }
            return nome;
        } finally {
            if (temp != null) {
                try {
                    apagarPasta(temp);
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** Já existe um mundo com esse nome no servidor: pergunta, guarda um backup e apaga o antigo. */
    private void substituirMundo(File dir, File destino, String nome) throws Exception {
        if (new File(destino, "level.dat").isFile()) {
            if (!confirmar("Já existe um mundo chamado \"" + nome + "\" neste servidor.\n"
                    + "Guardar um backup dele e substituir pelo novo?", "Substituir mundo")) {
                throw new Cancelado();
            }
            File z = new File(pastaBackups(dir), nome + "-antes-" + carimbo() + ".zip");
            z.getParentFile().mkdirs();
            log("Guardando o mundo antigo em: " + z);
            zipPasta(destino, z);
        }
        apagarPasta(destino);
    }

    private boolean confirmar(String texto, String titulo) throws Exception {
        if (AUTOTESTE != null) return true;
        final int[] r = {JOptionPane.NO_OPTION};
        SwingUtilities.invokeAndWait(() -> r[0] = JOptionPane.showConfirmDialog(
                this, texto, titulo, JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE));
        return r[0] == JOptionPane.YES_OPTION;
    }

    // ---- backups

    private File dirServidorAtual() {
        File d = dirAtual;
        if (servidor != null && d != null && d.isDirectory()) return d;
        String versao = String.valueOf(versaoBox.getEditor().getItem()).trim();
        String pasta = pastaField.getText().trim();
        File base = new File(pasta.isEmpty() ? pastaBase.getPath() : pasta);
        File cand;
        if (tipo() == 0) {
            cand = new File(base, bedrockChk.isSelected() ? versao + "-paper" : versao);
        } else {
            String fv = forgeField.getText().trim();
            String pre = versao + "-" + TIPOS[tipo()] + "-";
            cand = fv.isEmpty() ? null : new File(base, pre + fv);
            if (cand == null) {
                File[] ds = base.listFiles((x, n) -> n.startsWith(pre) && new File(x, n).isDirectory());
                if (ds != null) for (File x : ds) if (cand == null || x.lastModified() > cand.lastModified()) cand = x;
            }
        }
        if (cand != null && cand.isDirectory()) return cand;
        return d != null && d.isDirectory() && !versao.isEmpty() && d.getName().startsWith(versao) ? d : null;
    }

    private static String carimbo() {
        return new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
    }

    private static String nomeMundo(File dir) {
        Properties p = new Properties();
        try (Reader r = new InputStreamReader(
                new FileInputStream(new File(dir, "server.properties")), StandardCharsets.ISO_8859_1)) {
            p.load(r);
        } catch (IOException e) {
            return "world";
        }
        String n = p.getProperty("level-name", "world").trim();
        return n.isEmpty() ? "world" : n;
    }

    private void setBackupBotoes(boolean ligado) {
        backupAgoraBtn.setEnabled(ligado);
        exportarBtn.setEnabled(ligado);
    }

    /** Copia o mundo para um .zip. destino == null: pasta backups do servidor (e apaga os mais antigos). */
    private void executarBackup(final File destino, final boolean podar) {
        final File dir = dirServidorAtual();
        if (dir == null) {
            JOptionPane.showMessageDialog(this, "Ainda não existe um servidor para fazer backup.\n"
                    + "Inicie o servidor ao menos uma vez.");
            return;
        }
        if (backupEmAndamento) {
            log("Já existe um backup em andamento.");
            return;
        }
        backupEmAndamento = true;
        final boolean rodando = servidor != null;
        final int manter = (Integer) backupManterSpin.getValue();
        final String mundoNome = mundoAtivo(dir);
        final File pastaBk = pastaBackups(dir);
        setBackupBotoes(false);
        new Thread(() -> {
            boolean desligouSalvamento = false;
            try {
                if (rodando) {
                    java.util.concurrent.CountDownLatch espera = new java.util.concurrent.CountDownLatch(1);
                    salvouLatch = espera;
                    enviar("save-off");
                    desligouSalvamento = true;
                    enviar("save-all flush");
                    if (!espera.await(60, TimeUnit.SECONDS)) {
                        log("Aviso: o servidor demorou para salvar; o backup pode estar incompleto.");
                    }
                }
                File alvo = destino != null ? destino : new File(pastaBk, mundoNome + "-" + carimbo() + ".zip");
                File z = zipMundo(dir, mundoNome, alvo);
                if (z == null) {
                    log("Ainda não existe um mundo para salvar. Inicie o servidor uma vez primeiro.");
                } else {
                    log("Backup salvo: " + z + " (" + (z.length() / 1024 / 1024) + " MB)");
                    if (podar && destino == null) podarBackups(pastaBk, mundoNome, manter);
                }
            } catch (Exception e) {
                log("Falha no backup: " + e.getMessage());
            } finally {
                salvouLatch = null;
                if (desligouSalvamento) enviar("save-on");
                backupEmAndamento = false;
                SwingUtilities.invokeLater(() -> {
                    setBackupBotoes(true);
                    atualizarListaBackups();
                    loadoutsList.repaint();
                });
            }
        }).start();
    }

    private static File zipMundo(File dir, String nomeMundo, File destino) throws IOException {
        File mundo = new File(dir, nomeMundo);
        if (!new File(mundo, "level.dat").isFile()) return null;
        File pai = destino.getAbsoluteFile().getParentFile();
        if (pai != null) pai.mkdirs();
        zipPasta(mundo, destino);
        return destino;
    }

    private static void podarBackups(File pasta, String mundo, int manter) {
        String prefixo = mundo + "-";
        File[] fs = pasta.listFiles(
                (d, n) -> n.startsWith(prefixo) && n.matches(".*-\\d{8}-\\d{6}\\.zip") && !n.contains("-antes-"));
        if (fs == null || fs.length <= manter) return;
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int k = manter; k < fs.length; k++) fs[k].delete();
    }

    private void iniciarTimerBackup() {
        pararTimerBackup();
        jogouDesdeBackup = false;
        if (!backupAgendadoChk.isSelected()) {
            atualizarProximoBackup();
            return;
        }
        int min = (Integer) backupMinSpin.getValue();
        backupTimer = new javax.swing.Timer(min * 60_000, e -> backupAgendado());
        backupTimer.setRepeats(true);
        backupTimer.start();
        proximoBackupMs = System.currentTimeMillis() + min * 60_000L;
        atualizarProximoBackup();
        log("Backup agendado ligado: a cada " + min + " minutos (guardando os últimos "
                + backupManterSpin.getValue() + ").");
    }

    private void backupAgendado() {
        int min = (Integer) backupMinSpin.getValue();
        proximoBackupMs = System.currentTimeMillis() + min * 60_000L;
        boolean alguemOnline;
        synchronized (jogadores) {
            alguemOnline = !jogadores.isEmpty();
        }
        if (backupPularChk.isSelected() && !jogouDesdeBackup && !alguemOnline) {
            log("Backup agendado pulado: ninguém jogou desde o último backup.");
        } else if (servidor != null && online) {
            jogouDesdeBackup = alguemOnline;
            log("Backup agendado...");
            executarBackup(null, true);
        }
        atualizarProximoBackup();
    }

    /** Mudou a opção com o servidor rodando: reprograma na hora. */
    private void reprogramarBackup() {
        if (servidor != null && online) iniciarTimerBackup();
        else atualizarProximoBackup();
    }

    private void atualizarProximoBackup() {
        if (!backupAgendadoChk.isSelected()) {
            backupProximoLbl.setText("Backup agendado desligado.");
        } else if (backupTimer == null) {
            backupProximoLbl.setText("Backup agendado: começa a contar quando o servidor ficar online.");
        } else {
            backupProximoLbl.setText("Próximo backup agendado: "
                    + new SimpleDateFormat("HH:mm").format(new Date(proximoBackupMs)));
        }
    }

    private void pararTimerBackup() {
        if (backupTimer != null) {
            backupTimer.stop();
            backupTimer = null;
        }
        atualizarProximoBackup();
    }

    // ---- arquivos e pastas

    private static String sanitizarNome(String s) {
        String n = s == null ? "" : s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (n.endsWith(".")) n = n.substring(0, n.length() - 1).trim();
        return n.isEmpty() ? "world" : n;
    }

    /** Nome do tipo de mundo no server.properties (mudou na 1.19.3). */
    private static String tipoMundoValor(String mc, int i) {
        boolean novo = false;
        Matcher m = Pattern.compile("^1\\.(\\d+)(?:\\.(\\d+))?").matcher(mc);
        if (m.find()) {
            int minor = Integer.parseInt(m.group(1));
            int patch = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            novo = minor > 19 || (minor == 19 && patch >= 3);
        } else {
            Matcher y = Pattern.compile("^(\\d+)\\.").matcher(mc);
            if (y.find() && Integer.parseInt(y.group(1)) > 1) novo = true;
        }
        String[] antigo = {"default", "flat", "largebiomes", "amplified"};
        String[] moderno = {"minecraft:normal", "minecraft:flat", "minecraft:large_biomes", "minecraft:amplified"};
        return (novo ? moderno : antigo)[Math.max(0, Math.min(i, 3))];
    }

    /** Acha a pasta que contém o level.dat (a mais próxima do topo). Mais de um mundo: erro. */
    private static File acharLevelDat(File raiz) throws IOException {
        List<Path> achados = new ArrayList<>();
        try (java.util.stream.Stream<Path> s = Files.walk(raiz.toPath(), 4)) {
            s.filter(p -> p.getFileName() != null && p.getFileName().toString().equals("level.dat")
                    && !p.toString().contains("__MACOSX")).forEach(achados::add);
        }
        if (achados.isEmpty()) return null;
        int menor = achados.stream().mapToInt(Path::getNameCount).min().getAsInt();
        List<Path> topo = new ArrayList<>();
        for (Path p : achados) if (p.getNameCount() == menor) topo.add(p);
        if (topo.size() > 1) {
            throw new IOException("Há mais de um mundo dentro de " + raiz.getName()
                    + ". Escolha a pasta de um mundo só (a que tem o level.dat).");
        }
        return topo.get(0).getParent().toFile();
    }

    private static void zipPasta(File pasta, File zip) throws IOException {
        final Path raiz = pasta.toPath();
        final String base = pasta.getName();
        try (ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(zip)))) {
            Files.walkFileTree(raiz, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs)
                        throws IOException {
                    if (file.getFileName().toString().equals("session.lock")) return FileVisitResult.CONTINUE;
                    byte[] dados;
                    try {
                        dados = Files.readAllBytes(file);
                    } catch (IOException e) {
                        return FileVisitResult.CONTINUE; // arquivo em uso: pula
                    }
                    out.putNextEntry(new ZipEntry(base + "/" + raiz.relativize(file).toString().replace('\\', '/')));
                    out.write(dados);
                    out.closeEntry();
                    return FileVisitResult.CONTINUE;
                }
            });
        }
    }

    private static void descompactar(File zip, File destino) throws IOException {
        Path raiz = destino.toPath().toAbsolutePath().normalize();
        try (ZipInputStream in = new ZipInputStream(
                new BufferedInputStream(new FileInputStream(zip)), StandardCharsets.UTF_8)) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                Path alvo = raiz.resolve(e.getName().replace('\\', '/')).normalize();
                if (!alvo.startsWith(raiz)) throw new IOException("Arquivo .zip suspeito: " + e.getName());
                if (e.isDirectory()) {
                    Files.createDirectories(alvo);
                } else {
                    Files.createDirectories(alvo.getParent());
                    Files.copy(in, alvo, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /** Pastas do jogo (ao lado de "mods") que o servidor também precisa: scripts, itens e configs do modpack. */
    private static final String[] PASTAS_PACK = {"config", "defaultconfigs", "kubejs", "scripts", "openloader",
            "global_packs", "paxi", "packmenu", "patchouli_books", "customnpcs"};

    /** NPCs clonados do CustomNPCs (usados pelo InControl e pelas quests) precisam existir dentro do mundo. */
    private void copiarClonesParaMundo(File dir, String modsDir) {
        try {
            File jogo = new File(modsDir).getAbsoluteFile().getParentFile();
            if (jogo == null) return;
            File clones = new File(jogo, "customnpcs/clones");
            String mundo = nomeMundo(dir);
            if (!clones.isDirectory() || mundo == null) return;
            File destino = new File(new File(dir, mundo), "customnpcs/clones");
            if (!new File(dir, mundo).isDirectory()) return;
            int[] n = {0};
            Path o = clones.toPath(), d = destino.toPath();
            Files.walkFileTree(o, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path p, java.nio.file.attribute.BasicFileAttributes a)
                        throws IOException {
                    Files.createDirectories(d.resolve(o.relativize(p).toString()));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path f, java.nio.file.attribute.BasicFileAttributes a)
                        throws IOException {
                    Path alvo = d.resolve(o.relativize(f).toString());
                    if (!Files.exists(alvo)) {
                        Files.copy(f, alvo);
                        n[0]++;
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
            if (n[0] > 0) log("NPCs clonados (CustomNPCs) colocados no mundo \"" + mundo + "\": " + n[0] + " arquivo(s).");
        } catch (Exception e) {
            log("Aviso: não consegui copiar os NPCs clonados (" + e.getMessage() + ")");
        }
    }

    private void copiarConfigsDoPack(File dir, String modsDir) {
        File jogo = new File(modsDir).getAbsoluteFile().getParentFile();
        if (jogo == null) return;
        for (String nome : PASTAS_PACK) {
            File origem = new File(jogo, nome);
            if (!origem.isDirectory()) continue;
            try {
                copiarPasta(origem, new File(dir, nome));
                log("Copiado do jogo: " + nome + "/");
            } catch (IOException e) {
                log("Aviso: não consegui copiar " + nome + "/ (" + e.getMessage() + ")");
            }
        }
    }

    /** Copia a pasta toda, menos as pastas/arquivos de primeiro nível citados em "excluir". */
    private static void copiarPastaExceto(File origem, File destino, Set<String> excluir) throws IOException {
        destino.mkdirs();
        File[] itens = origem.listFiles();
        if (itens == null) return;
        for (File f : itens) {
            if (excluir.contains(f.getName())) continue;
            if (f.isDirectory()) copiarPasta(f, new File(destino, f.getName()));
            else Files.copy(f.toPath(), new File(destino, f.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void copiarPasta(File origem, File destino) throws IOException {
        final Path o = origem.toPath();
        final Path d = destino.toPath();
        Files.walkFileTree(o, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, java.nio.file.attribute.BasicFileAttributes a)
                    throws IOException {
                Files.createDirectories(d.resolve(o.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes a)
                    throws IOException {
                if (!file.getFileName().toString().equals("session.lock")) {
                    Files.copy(file, d.resolve(o.relativize(file).toString()), StandardCopyOption.REPLACE_EXISTING);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void apagarPasta(File pasta) throws IOException {
        if (!pasta.exists()) return;
        Files.walkFileTree(pasta.toPath(), new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes a)
                    throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    // ------------------------------------------------ Utilitários

    private String baixarTexto(String url) throws Exception {
        HttpResponse<String> r = http.send(
                HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "Fogueira/1.0").build(),
                HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) throw new IOException("HTTP " + r.statusCode() + " em " + url);
        return r.body();
    }

    private static String grupo(String texto, String regex) {
        Matcher m = Pattern.compile(regex).matcher(texto);
        return m.find() ? m.group(1) : null;
    }

    private static boolean portaLivre(int porta) {
        try (ServerSocket s = new ServerSocket(porta)) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static String sha1(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // ================================================================== Fogueira: visual

    static final String VERSAO_APP = "3.0.10";
    static final Color COR_FUNDO = new Color(0x14110F);
    static final Color COR_CARTAO = new Color(0x1E1916);
    static final Color COR_BORDA = new Color(0x342A23);
    static final Color COR_TEXTO = new Color(0xF2ECE6);
    static final Color COR_SUAVE = new Color(0xA8998B);
    /** Cores da marca Fogueira. */
    static final Color BRASA = new Color(0xF97316);
    static final Color BRASA_CLARA = new Color(0xFB923C);
    static final Color CHAMA = new Color(0xFBBF24);
    static final Color VERDE = new Color(0x22C55E);
    static final Color VERDE_CLARO = new Color(0x4ADE80);
    static final Color AZUL = new Color(0x3B82F6);
    static final Color VERMELHO = new Color(0xEF4444);
    static final Color AMARELO = new Color(0xF59E0B);
    static boolean temaFlat;

    private final JButton salvarAgoraBtn = new Botao("Salvar agora", AZUL, Icone.SALVAR);
    private final PilulaStatus pilula = new PilulaStatus();
    private final JLabel jogadoresChip = new Chip("Jogadores: 0");
    private final JLabel tempoChip = new Chip("Tempo online: --");
    private final JLabel salvoChip = new Chip("Último salvamento: --");
    private final Set<String> jogadores = Collections.synchronizedSet(new TreeSet<>(String.CASE_INSENSITIVE_ORDER));
    private volatile boolean online;
    private volatile long onlineDesdeMs;
    private volatile boolean salvandoManual;
    private javax.swing.Timer salvarTimeout;
    private javax.swing.Timer relogio;
    // nomes de conta não original podem ter caracteres fora do padrão; o "]: " antes impede pegar mensagem de chat
    private static final String NOME_JOGADOR = "([^\\s<>\\[\\]:]{1,40})";
    private static final Pattern P_ENTROU = Pattern.compile("\\]: " + NOME_JOGADOR
            + "(?: \\(formerly known as [^)]*\\))? joined the game");
    private static final Pattern P_LOGIN = Pattern.compile("\\]: " + NOME_JOGADOR + "\\[[^\\]]*\\] logged in with entity id");
    private static final Pattern P_SAIU = Pattern.compile("\\]: " + NOME_JOGADOR + " left the game");
    private static final Pattern P_PERDEU = Pattern.compile("\\]: " + NOME_JOGADOR + " lost connection:");
    private static final Pattern P_LISTA = Pattern.compile(
            "There are (\\d+) (?:of a max(?: of)?|/) ?(\\d+) players online:?\\s*(.*)$");
    private static final Pattern P_ANSI = Pattern.compile("\u001B\\[[0-9;?]*[A-Za-z]|§.");

    /** Cabeçalho, barra de status, console colorido e atalhos. Chamado no fim do construtor. */
    private void montarVisual(JSplitPane divisor, JPanel painelConsole) {
        setIconImages(Arrays.asList(iconeApp(16), iconeApp(32), iconeApp(64), iconeApp(128)));
        getContentPane().setBackground(COR_FUNDO);

        // ---- cabeçalho
        JPanel cab = new Cabecalho();
        cab.setLayout(new BorderLayout());
        cab.setBorder(BorderFactory.createEmptyBorder(14, 18, 12, 18));

        JPanel marca = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0));
        marca.setOpaque(false);
        JLabel logo = new JLabel(new ImageIcon(iconeApp(46)));
        JPanel titulos = new JPanel(new GridLayout(2, 1));
        titulos.setOpaque(false);
        JLabel titulo = new JLabel("Fogueira");
        titulo.setFont(fonteBase().deriveFont(Font.BOLD, 24f));
        titulo.setForeground(Color.WHITE);
        JLabel sub = new JLabel("O servidor da galera, com um clique  ·  v" + VERSAO_APP);
        sub.setFont(fonteBase().deriveFont(12.5f));
        sub.setForeground(COR_SUAVE);
        titulos.add(titulo);
        titulos.add(sub);
        marca.add(logo);
        marca.add(titulos);

        JPanel acoes = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 6));
        acoes.setOpaque(false);
        salvarAgoraBtn.setToolTipText("Salva o mundo agora (save-all). Atalho: Ctrl+S");
        salvarAgoraBtn.setEnabled(false);
        JButton verificarBtn = new JButton("Verificar tudo");
        verificarBtn.setToolTipText("Confere Java, memória, porta, VPN, túnel e mods antes de iniciar");
        verificarBtn.putClientProperty("JButton.buttonType", "borderless");
        verificarBtn.setForeground(BRASA_CLARA);
        verificarBtn.setFont(fonteBase().deriveFont(Font.BOLD, 13f));
        verificarBtn.addActionListener(e -> verificarTudo());
        acoes.add(verificarBtn);
        acoes.add(salvarAgoraBtn);
        acoes.add(pararBtn);
        acoes.add(iniciarBtn);

        JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        chips.setOpaque(false);
        JPanel linhaStatus = new JPanel(new BorderLayout(6, 0));
        linhaStatus.setOpaque(false);
        linhaStatus.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        statusLabel.setForeground(COR_TEXTO);
        statusLabel.setFont(fonteBase().deriveFont(13f));
        chips.add(pilula);
        chips.add(jogadoresChip);
        chips.add(tempoChip);
        chips.add(salvoChip);
        chips.add(loadoutChip);
        chips.add(desempenhoChip);
        desempenhoChip.setToolTipText("Desempenho do servidor (detalhes na aba Desempenho)");
        linhaStatus.add(chips, BorderLayout.WEST);
        linhaStatus.add(statusLabel, BorderLayout.CENTER);

        cab.add(marca, BorderLayout.WEST);
        cab.add(acoes, BorderLayout.EAST);
        cab.add(linhaStatus, BorderLayout.SOUTH);

        // ---- console
        console.setEditable(false);
        console.setBackground(new Color(0x0E0B09));
        console.setForeground(new Color(0xC9D1D9));
        console.setCaretColor(BRASA_CLARA);
        console.setFont(fonteMono(12.5f));
        console.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        JPanel tituloConsole = new JPanel(new BorderLayout());
        tituloConsole.setOpaque(false);
        tituloConsole.setBorder(BorderFactory.createEmptyBorder(8, 12, 6, 12));
        JLabel tc = new JLabel("Console do servidor", Icone.CONSOLE, SwingConstants.LEFT);
        tc.setIconTextGap(8);
        tc.setFont(fonteBase().deriveFont(Font.BOLD, 13f));
        tc.setForeground(COR_TEXTO);
        JButton limpar = new JButton("Limpar");
        limpar.putClientProperty("JButton.buttonType", "borderless");
        limpar.addActionListener(e -> console.setText(""));
        tituloConsole.add(tc, BorderLayout.WEST);
        JButton expandir = new JButton("Expandir");
        expandir.putClientProperty("JButton.buttonType", "borderless");
        expandir.setToolTipText("Deixa o console maior ou menor");
        expandir.addActionListener(e -> {
            boolean grande = divisor.getDividerLocation() < divisor.getHeight() * 0.5;
            divisor.setDividerLocation(grande ? 0.74 : 0.28);
            expandir.setText(grande ? "Expandir" : "Recolher");
        });
        divisor.addComponentListener(new java.awt.event.ComponentAdapter() {
            private boolean ajustado;

            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                if (!ajustado && divisor.getHeight() > 200) {
                    ajustado = true;
                    divisor.setDividerLocation(0.74);
                }
            }
        });
        JPanel botoesConsole = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        botoesConsole.setOpaque(false);
        JButton relatorio = new JButton("Exportar relatório");
        relatorio.putClientProperty("JButton.buttonType", "borderless");
        relatorio.setToolTipText("Gera um .zip com os logs e as configurações para mandar a quem te ajuda");
        relatorio.addActionListener(e -> exportarRelatorio());
        botoesConsole.add(relatorio);
        botoesConsole.add(expandir);
        botoesConsole.add(limpar);
        tituloConsole.add(botoesConsole, BorderLayout.EAST);
        painelConsole.add(tituloConsole, BorderLayout.NORTH);
        painelConsole.setBackground(COR_CARTAO);
        comandoField.putClientProperty("JTextField.placeholderText",
                "Digite um comando (Tab completa, ↑/↓ escolhem, Enter envia). Ex.: op SeuNick, time set day");
        for (Component comp : painelConsole.getComponents()) {
            if (comp instanceof JScrollPane) {
                ((JScrollPane) comp).setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, COR_BORDA));
                ((JScrollPane) comp).getViewport().setBackground(console.getBackground());
            }
        }

        // ---- abas
        abas.setIconAt(0, Icone.SERVIDOR);
        abas.setIconAt(1, Icone.JOGADORES);
        abas.setIconAt(2, Icone.GRAFICO);
        abas.setIconAt(3, Icone.MODS);
        abas.setIconAt(4, Icone.MAPA);
        abas.setIconAt(5, Icone.SALVAR);
        abas.addChangeListener(e -> {
            if (abas.getSelectedIndex() == 1) atualizarListasJogadores();
            if (abas.getSelectedIndex() == 3) abrirAbaMods();
        });
        abas.putClientProperty("JTabbedPane.tabHeight", 42);
        abas.putClientProperty("JTabbedPane.tabIconPlacement", SwingConstants.LEADING);
        abas.setFont(fonteBase().deriveFont(Font.BOLD, 13f));
        transparente(abas);

        divisor.setBorder(BorderFactory.createEmptyBorder());
        divisor.setDividerSize(8);
        divisor.setBackground(COR_FUNDO);
        add(cab, BorderLayout.NORTH);

        // ---- ações
        salvarAgoraBtn.addActionListener(e -> salvarAgora());
        getRootPane().registerKeyboardAction(e -> salvarAgora(),
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_S, java.awt.event.InputEvent.CTRL_DOWN_MASK),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        montarSugestoes();
        relogio = new javax.swing.Timer(1000, e -> atualizarRelogio());
        relogio.start();
        portaSpin.setEditor(new JSpinner.NumberEditor(portaSpin, "#"));
        ramSpin.setEditor(new JSpinner.NumberEditor(ramSpin, "#"));
        definirStatus("Parado");
        setMinimumSize(new Dimension(900, 700));
    }

    /** Deixa painéis, checkboxes e radios sem fundo próprio, para o cartão aparecer por trás. */
    private static void transparente(Container raiz) {
        for (Component comp : raiz.getComponents()) {
            if (comp instanceof JPanel || comp instanceof JCheckBox || comp instanceof JRadioButton
                    || comp instanceof JLabel) {
                ((JComponent) comp).setOpaque(false);
            }
            if (comp instanceof JScrollPane) {
                JScrollPane sp = (JScrollPane) comp;
                Component vista = sp.getViewport().getView();
                if (vista instanceof JPanel) {
                    sp.getViewport().setBackground(COR_FUNDO);
                    sp.setBackground(COR_FUNDO);
                }
            }
            if (comp instanceof Container && !(comp instanceof JList) && !(comp instanceof JComboBox)
                    && !(comp instanceof JSpinner) && !(comp instanceof javax.swing.text.JTextComponent)) {
                transparente((Container) comp);
            }
        }
    }

    private void atualizarRelogio() {
        if (online && onlineDesdeMs > 0) {
            long s = (System.currentTimeMillis() - onlineDesdeMs) / 1000;
            tempoChip.setText(String.format("Tempo online: %02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60));
        } else {
            tempoChip.setText("Tempo online: --");
        }
        jogadoresChip.setText("Jogadores: " + jogadores.size());
        synchronized (jogadores) {
            jogadoresChip.setToolTipText(jogadores.isEmpty() ? "Ninguém conectado" : String.join(", ", jogadores));
        }
        sincronizarOnline();
    }

    /** Lê cada linha do servidor para status, jogadores e confirmação do salvamento manual. */
    private void analisarLinha(String l) {
        if (l.contains("Done (") && !online) {
            online = true;
            onlineDesdeMs = System.currentTimeMillis();
            lerComandosDoServidor();
            atualizarListasJogadores();
            SwingUtilities.invokeLater(this::iniciarMonitor);
            SwingUtilities.invokeLater(() -> {
                salvarAgoraBtn.setEnabled(true);
                toast("Servidor online! Seus amigos já podem entrar.", VERDE);
            });
        }
        if (l.contains("Saved the game")) SwingUtilities.invokeLater(this::salvamentoConfirmado);
        if (bedrockAtivo) {
            Matcher mg = P_GEYSER_PORTA.matcher(l);
            if (mg.find()) {
                portaBedrock = Integer.parseInt(mg.group(1));
                SwingUtilities.invokeLater(() -> {
                    String lan = ipLan();
                    bedrockField.setText((lan != null ? lan : "localhost") + "   porta " + portaBedrock);
                });
            }
            if (l.contains("Done (")) {
                File d = dirAtual;
                if (d != null && ajustarConfigGeyser(d)) {
                    log("Ajustei o Geyser para usar o Floodgate (Bedrock entra sem conta Java). "
                            + "Pare e inicie o servidor uma vez para valer.");
                    SwingUtilities.invokeLater(() -> toast("Bedrock: reinicie o servidor uma vez para concluir.", AMARELO));
                }
            }
        }
        if (l.indexOf("joined the game") < 0 && l.indexOf("logged in with") < 0 && l.indexOf("left the game") < 0
                && l.indexOf("lost connection") < 0) return;
        String s = limparCores(l);
        Matcher m = P_ENTROU.matcher(s);
        if (!m.find()) m = P_LOGIN.matcher(s);
        if (m.find(0)) jogadorEntrou(m.group(1));
        m = P_SAIU.matcher(s);
        if (!m.find()) m = P_PERDEU.matcher(s);
        if (m.find(0)) jogadores.remove(m.group(1));
    }

    /** Tira cores ANSI e códigos § que alguns servidores com mods mandam junto do texto. */
    static String limparCores(String l) {
        return l.indexOf('\u001B') < 0 && l.indexOf('§') < 0 ? l : P_ANSI.matcher(l).replaceAll("");
    }

    private void jogadorEntrou(String n) {
        jogouDesdeBackup = true;
        if (jogadores.add(n)) SwingUtilities.invokeLater(() -> toast(n + " entrou no servidor", AZUL));
    }

    /** Resposta do "list" que o monitor manda: corrige a lista mesmo se a mensagem de entrada não apareceu. */
    private boolean capturarLista(String l) {
        if (System.currentTimeMillis() - ultimaConsultaLista > 4000) return false;
        Matcher m = P_LISTA.matcher(limparCores(l));
        if (!m.find()) return false;
        int qtd = Integer.parseInt(m.group(1));
        Set<String> nomes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String parte : m.group(3).split(",")) {
            String n = parte.trim().replaceAll("\\s*\\([0-9a-fA-F-]{32,36}\\)$", "").trim();
            if (!n.isEmpty() && !n.contains(" ")) nomes.add(n);
        }
        listaRespondeu = true;
        if (nomes.size() != qtd) return true; // formato diferente (versão antiga ou mod): não mexe
        synchronized (jogadores) {
            jogadores.retainAll(nomes);
        }
        for (String n : nomes) jogadorEntrou(n);
        return true;
    }

    /** Comando que lista os jogadores com o nome da conta (não o apelido). */
    private String comandoLista() {
        int[] n = numeros(versaoServAtual == null ? "" : versaoServAtual);
        boolean antigo = n.length >= 2 && n[0] == 1 && n[1] < 13;
        return antigo ? "list" : "list uuids";
    }

    /** Botão "Salvar agora": pede ao servidor para gravar o mundo no disco (save-all flush). */
    private void salvarAgora() {
        if (servidor == null) {
            toast("O servidor não está rodando.", AMARELO);
            return;
        }
        if (!online) {
            toast("Espere o servidor terminar de carregar para salvar.", AMARELO);
            return;
        }
        if (salvandoManual) return;
        salvandoManual = true;
        salvarAgoraBtn.setEnabled(false);
        salvarAgoraBtn.setText("Salvando...");
        log("> save-all flush");
        enviar("save-all flush");
        if (salvarTimeout != null) salvarTimeout.stop();
        salvarTimeout = new javax.swing.Timer(90_000, e -> {
            if (!salvandoManual) return;
            salvandoManual = false;
            salvarAgoraBtn.setText("Salvar agora");
            salvarAgoraBtn.setEnabled(servidor != null && online);
            toast("O servidor não confirmou o salvamento. Veja o console.", VERMELHO);
        });
        salvarTimeout.setRepeats(false);
        salvarTimeout.start();
    }

    private void salvamentoConfirmado() {
        String hora = new SimpleDateFormat("HH:mm:ss").format(new Date());
        salvoChip.setText("Último salvamento: " + hora);
        if (!salvandoManual) return;
        salvandoManual = false;
        if (salvarTimeout != null) salvarTimeout.stop();
        salvarAgoraBtn.setText("Salvar agora");
        salvarAgoraBtn.setEnabled(servidor != null && online);
        log("Mundo salvo manualmente às " + hora + ".");
        toast("Mundo salvo com sucesso!", VERDE);
    }

    private void resetarVisualParado() {
        pararMonitor();
        online = false;
        onlineDesdeMs = 0;
        jogadores.clear();
        salvandoManual = false;
        if (salvarTimeout != null) salvarTimeout.stop();
        salvarAgoraBtn.setText("Salvar agora");
        salvarAgoraBtn.setEnabled(false);
        atualizarRelogio();
    }

    private static PilulaStatus.Estado estadoDe(String s) {
        if (s.startsWith("ONLINE")) return PilulaStatus.Estado.ONLINE;
        if (s.startsWith("Parado (erro)")) return PilulaStatus.Estado.ERRO;
        if (s.startsWith("Parado")) return PilulaStatus.Estado.PARADO;
        if (s.startsWith("Parando")) return PilulaStatus.Estado.PARANDO;
        return PilulaStatus.Estado.INICIANDO;
    }

    // ---- console colorido

    private static final javax.swing.text.SimpleAttributeSet[] ESTILOS = new javax.swing.text.SimpleAttributeSet[7];
    static {
        Color[] cores = {new Color(0xAAB4C0), new Color(0xE6E9EE), new Color(0xFBBF24), new Color(0xF87171),
                new Color(0x60A5FA), VERDE_CLARO, new Color(0xC4B5FD)};
        for (int i = 0; i < cores.length; i++) {
            ESTILOS[i] = new javax.swing.text.SimpleAttributeSet();
            javax.swing.text.StyleConstants.setForeground(ESTILOS[i], cores[i]);
        }
        javax.swing.text.StyleConstants.setBold(ESTILOS[5], true);
    }

    private static javax.swing.text.AttributeSet estiloLinha(String s) {
        if (s.startsWith("> ")) return ESTILOS[4];
        if (s.contains("/ERROR]") || s.contains("/FATAL]") || s.contains("Exception") || s.contains("[MISSING]")
                || s.startsWith("Falha") || s.startsWith("Erro") || s.startsWith("ERRO")) return ESTILOS[3];
        if (s.contains("/WARN]") || s.startsWith("Aviso") || s.startsWith("AVISO")) return ESTILOS[2];
        if (s.contains("Done (") || s.contains("Saved the game") || s.startsWith("Mundo salvo")
                || s.startsWith("Backup salvo")) return ESTILOS[5];
        if (s.contains("joined the game") || s.contains("left the game")) return ESTILOS[6];
        if (s.startsWith("[")) return ESTILOS[0];
        return ESTILOS[1];
    }

    // ---- fontes e ícone

    static Font fonteBase() {
        Font f = UIManager.getFont("Label.font");
        return f != null ? f : new Font(Font.SANS_SERIF, Font.PLAIN, 13);
    }

    static Font fonteMono(float tam) {
        Set<String> familias = new HashSet<>(Arrays.asList(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String n : new String[]{"JetBrains Mono", "Cascadia Mono", "Cascadia Code", "Consolas", "Menlo",
                "DejaVu Sans Mono"}) {
            if (familias.contains(n)) return new Font(n, Font.PLAIN, Math.round(tam));
        }
        return new Font(Font.MONOSPACED, Font.PLAIN, Math.round(tam));
    }

    static java.awt.image.BufferedImage iconeApp(int tam) {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(tam, tam,
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        desenharFogueira(g, 0, 0, tam, 0);
        g.dispose();
        return img;
    }

    /** Desenha a fogueira do app (lenha cruzada, pedrinhas e chama). fase anima a chama (0 = parada). */
    static void desenharFogueira(Graphics2D g0, float x, float y, float s, float fase) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.translate(x, y);
        g.scale(s / 100f, s / 100f);
        // brilho no chão
        g.setPaint(new RadialGradientPaint(new java.awt.geom.Point2D.Float(50, 84), 46, new float[]{0f, 1f},
                new Color[]{new Color(251, 146, 60, 110), new Color(251, 146, 60, 0)}));
        g.fill(new java.awt.geom.Ellipse2D.Float(4, 64, 92, 40));
        // lenha cruzada
        for (int lado = -1; lado <= 1; lado += 2) {
            Graphics2D gl = (Graphics2D) g.create();
            gl.rotate(Math.toRadians(lado * 22), 50, 82);
            gl.setPaint(new GradientPaint(0, 74, new Color(0x9A5B2E), 0, 90, new Color(0x5C3317)));
            gl.fill(new java.awt.geom.RoundRectangle2D.Float(12, 74, 76, 15, 14, 14));
            gl.setColor(new Color(0xE2B07A));
            float ponta = lado < 0 ? 80 : 12;
            gl.fill(new java.awt.geom.Ellipse2D.Float(ponta, 74, 8, 15));
            gl.setColor(new Color(0x8B5A2B));
            gl.fill(new java.awt.geom.Ellipse2D.Float(ponta + 2.5f, 78.5f, 3, 6));
            gl.dispose();
        }
        // chama: externa (laranja), do meio (amarela) e miolo (clara)
        float f = (float) Math.sin(fase * 7) * 2.5f, f2 = (float) Math.cos(fase * 9) * 2f;
        chama(g, 50 + f2 * 0.4f, 80, 34, 70 + f, new Color(0xF97316), new Color(0xDC2626));
        chama(g, 50 - f2 * 0.3f, 80, 23, 50 - f * 0.6f, new Color(0xFACC15), new Color(0xF59E0B));
        chama(g, 50 + f2 * 0.2f, 80, 12, 28 + f * 0.4f, new Color(0xFEF9C3), new Color(0xFDE68A));
        g.dispose();
    }

    /** Uma "gota" de fogo com base em (cx, base), largura w e altura h. */
    private static void chama(Graphics2D g, float cx, float base, float w, float h, Color topo, Color fundo) {
        java.awt.geom.Path2D.Float p = new java.awt.geom.Path2D.Float();
        p.moveTo(cx, base - h);
        p.curveTo(cx + w * 0.15f, base - h * 0.62f, cx + w * 0.62f, base - h * 0.5f, cx + w * 0.5f, base - h * 0.18f);
        p.curveTo(cx + w * 0.42f, base + 1, cx - w * 0.42f, base + 1, cx - w * 0.5f, base - h * 0.18f);
        p.curveTo(cx - w * 0.6f, base - h * 0.45f, cx - w * 0.05f, base - h * 0.55f, cx, base - h);
        p.closePath();
        g.setPaint(new GradientPaint(0, base - h, topo, 0, base, fundo));
        g.fill(p);
    }


    /** Desenha um bloco de grama isométrico com textura de pixels. */
    static void desenharBloco(Graphics2D g0, float x, float y, float s) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Random r = new Random(7);
        int n = 8;
        // topo (grama)
        face(g, r, n, x, y + s / 4, s / 2, -s / 4, s / 2, s / 4,
                new Color[]{new Color(0x5DBB3F), new Color(0x4FA834), new Color(0x6BCB4A), new Color(0x47992E)},
                0, 0f);
        // esquerda (terra com borda de grama)
        face(g, r, n, x, y + s / 4, s / 2, s / 4, 0, s / 2,
                new Color[]{new Color(0x8B5A2B), new Color(0x7A4E25), new Color(0x9C6A38), new Color(0x6B4421)},
                2, 0.10f);
        // direita (mais escura)
        face(g, r, n, x + s / 2, y + s / 2, s / 2, -s / 4, 0, s / 2,
                new Color[]{new Color(0x8B5A2B), new Color(0x7A4E25), new Color(0x9C6A38), new Color(0x6B4421)},
                2, 0.28f);
        g.dispose();
    }

    private static void face(Graphics2D g0, Random r, int n, float ox, float oy, float ux, float uy, float vx,
                             float vy, Color[] pal, int faixaGrama, float sombra) {
        Graphics2D g = (Graphics2D) g0.create();
        g.transform(new java.awt.geom.AffineTransform(ux / n, uy / n, vx / n, vy / n, ox, oy));
        Color[] grama = {new Color(0x5DBB3F), new Color(0x4FA834), new Color(0x6BCB4A)};
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                boolean ehGrama = j < faixaGrama || (j == faixaGrama && r.nextInt(3) == 0);
                Color c = ehGrama ? grama[r.nextInt(grama.length)] : pal[r.nextInt(pal.length)];
                g.setColor(c);
                g.fill(new java.awt.geom.Rectangle2D.Float(i - 0.02f, j - 0.02f, 1.04f, 1.04f));
            }
        }
        if (sombra > 0) {
            g.setColor(new Color(0, 0, 0, Math.round(sombra * 255)));
            g.fill(new java.awt.geom.Rectangle2D.Float(-0.02f, -0.02f, n + 0.04f, n + 0.04f));
        }
        g.dispose();
    }

    // ---- notificações (toast)

    private int toastsAbertos;

    void toast(String msg, Color cor) {
        if (!isShowing()) return;
        final JLayeredPane lp = getLayeredPane();
        final Toast t = new Toast(msg, cor);
        Dimension d = t.getPreferredSize();
        final int baseY = lp.getHeight() - d.height - 24 - toastsAbertos * (d.height + 10);
        t.setBounds(lp.getWidth() - d.width - 24, baseY, d.width, d.height);
        toastsAbertos++;
        lp.add(t, JLayeredPane.POPUP_LAYER);
        final long inicio = System.currentTimeMillis();
        javax.swing.Timer tm = new javax.swing.Timer(16, null);
        tm.addActionListener(e -> {
            long dt = System.currentTimeMillis() - inicio;
            float a;
            if (dt < 220) a = dt / 220f;
            else if (dt < 3200) a = 1f;
            else a = Math.max(0f, 1f - (dt - 3200) / 400f);
            t.alfa = a;
            float sobe = dt < 220 ? (1 - a) * 14 : 0;
            t.setLocation(t.getX(), Math.round(baseY + sobe));
            t.repaint();
            if (dt >= 3600) {
                tm.stop();
                lp.remove(t);
                lp.repaint();
                toastsAbertos = Math.max(0, toastsAbertos - 1);
            }
        });
        tm.start();
    }

    static class Toast extends JComponent {
        private static final long serialVersionUID = 1L;
        final String msg;
        final Color cor;
        float alfa;

        Toast(String msg, Color cor) {
            this.msg = msg;
            this.cor = cor;
            setFont(fonteBase().deriveFont(Font.BOLD, 13f));
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            return new Dimension(fm.stringWidth(msg) + 56, 44);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alfa));
            int w = getWidth(), h = getHeight();
            g.setColor(new Color(0, 0, 0, 90));
            g.fillRoundRect(2, 4, w - 4, h - 4, 14, 14);
            g.setColor(new Color(0x2A221D));
            g.fillRoundRect(0, 0, w - 2, h - 4, 14, 14);
            g.setColor(cor);
            g.fillRoundRect(0, 0, 6, h - 4, 6, 6);
            g.fillOval(18, (h - 4) / 2 - 5, 10, 10);
            g.setColor(Color.WHITE);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(msg, 38, (h - 4 + fm.getAscent() - fm.getDescent()) / 2);
            g.dispose();
        }
    }

    // ---- componentes desenhados

    /** Botão arredondado com cor sólida e animação ao passar o mouse. */
    static class Botao extends JButton {
        private static final long serialVersionUID = 1L;
        private final Color cor;
        private float hover;
        private float alvo;
        private final javax.swing.Timer anim;

        @Override
        public void setEnabled(boolean b) {
            super.setEnabled(b);
            setCursor(Cursor.getPredefinedCursor(b ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            setForeground(b ? Color.WHITE : new Color(0x5B6675));
        }

        Botao(String texto, Color cor, Icon icone) {
            super(texto, icone);
            this.cor = cor;
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setForeground(Color.WHITE);
            setIconTextGap(8);
            setFont(fonteBase().deriveFont(Font.BOLD, 13.5f));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(BorderFactory.createEmptyBorder(10, 18, 10, 20));
            putClientProperty("JButton.buttonType", "borderless");
            anim = new javax.swing.Timer(15, e -> {
                hover += (alvo - hover) * 0.25f;
                if (Math.abs(alvo - hover) < 0.02f) {
                    hover = alvo;
                    ((javax.swing.Timer) e.getSource()).stop();
                }
                repaint();
            });
            addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseEntered(java.awt.event.MouseEvent e) {
                    alvo = 1;
                    anim.start();
                }

                @Override
                public void mouseExited(java.awt.event.MouseEvent e) {
                    alvo = 0;
                    anim.start();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            if (!isEnabled()) {
                g.setColor(new Color(0x1E1916));
                g.fillRoundRect(0, 0, w - 1, h - 1, 12, 12);
                g.setColor(COR_BORDA);
                g.drawRoundRect(0, 0, w - 1, h - 2, 12, 12);
                g.dispose();
                super.paintComponent(g0);
                return;
            }
            Color base = cor;
            if (isEnabled() && hover > 0) base = mistura(base, Color.WHITE, 0.14f * hover);
            if (getModel().isPressed()) base = mistura(base, Color.BLACK, 0.18f);
            if (isEnabled() && hover > 0) {
                g.setColor(new Color(cor.getRed(), cor.getGreen(), cor.getBlue(), Math.round(70 * hover)));
                g.fillRoundRect(0, 1, w, h, 14, 14);
            }
            g.setPaint(new GradientPaint(0, 0, mistura(base, Color.WHITE, 0.08f), 0, h, base));
            g.fillRoundRect(0, 0, w, h - 1, 12, 12);
            g.dispose();
            super.paintComponent(g0);
        }
    }

    static Color mistura(Color a, Color b, float t) {
        t = Math.max(0, Math.min(1, t));
        return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    /** Etiqueta arredondada (jogadores, tempo online, último salvamento). */
    static class Chip extends JLabel {
        private static final long serialVersionUID = 1L;

        Chip(String t) {
            super(t);
            setForeground(new Color(0xC9D1D9));
            setFont(fonteBase().deriveFont(12f));
            setBorder(BorderFactory.createEmptyBorder(5, 11, 5, 11));
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new Color(255, 255, 255, 18));
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, getHeight(), getHeight());
            g.setColor(new Color(255, 255, 255, 30));
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, getHeight(), getHeight());
            g.dispose();
            super.paintComponent(g0);
        }
    }

    /** Pílula de status com bolinha pulsando enquanto o servidor inicia. */
    static class PilulaStatus extends JComponent {
        private static final long serialVersionUID = 1L;

        enum Estado {
            PARADO("PARADO", new Color(0x6B7280)), INICIANDO("INICIANDO", AMARELO), ONLINE("ONLINE", VERDE),
            PARANDO("PARANDO", AMARELO), ERRO("ERRO", VERMELHO);
            final String texto;
            final Color cor;

            Estado(String t, Color c) {
                texto = t;
                cor = c;
            }
        }

        private Estado estado = Estado.PARADO;
        private float fase;

        PilulaStatus() {
            setFont(fonteBase().deriveFont(Font.BOLD, 12f));
            new javax.swing.Timer(40, e -> {
                fase += 0.08f;
                if (estado != Estado.PARADO && estado != Estado.ERRO) repaint();
            }).start();
        }

        void setEstado(Estado e) {
            estado = e;
            revalidate();
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            return new Dimension(fm.stringWidth(estado.texto) + 40, 26);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            Color c = estado.cor;
            g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 40));
            g.fillRoundRect(0, 0, w - 1, h - 1, h, h);
            g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 120));
            g.drawRoundRect(0, 0, w - 1, h - 1, h, h);
            float pulso = (float) (0.5 + 0.5 * Math.sin(fase * (estado == Estado.ONLINE ? 1.2 : 3)));
            int cy = h / 2;
            if (estado != Estado.PARADO && estado != Estado.ERRO) {
                int rr = Math.round(5 + 4 * pulso);
                g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.round(90 * (1 - pulso))));
                g.fillOval(15 - rr, cy - rr, rr * 2, rr * 2);
            }
            g.setColor(c);
            g.fillOval(10, cy - 5, 10, 10);
            g.setColor(mistura(c, Color.WHITE, 0.55f));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(estado.texto, 28, (h + fm.getAscent() - fm.getDescent()) / 2);
            g.dispose();
        }
    }

    /** Fundo do cabeçalho: degradê verde-escuro com pixels sutis e linha de destaque embaixo. */
    static class Cabecalho extends JPanel {
        private static final long serialVersionUID = 1L;

        Cabecalho() {
            javax.swing.Timer t = new javax.swing.Timer(60, e -> {
                if (isShowing()) repaint();
            });
            t.start();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            int w = getWidth(), h = getHeight();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, new Color(0x2A140A), w, h, new Color(0x15110E)));
            g.fillRect(0, 0, w, h);
            // calor vindo de baixo, à esquerda (onde fica a fogueira do logo)
            g.setPaint(new RadialGradientPaint(new java.awt.geom.Point2D.Float(70, h), Math.max(1, w * 0.45f),
                    new float[]{0f, 1f}, new Color[]{new Color(249, 115, 22, 70), new Color(249, 115, 22, 0)}));
            g.fillRect(0, 0, w, h);
            // brasas subindo
            double t = System.currentTimeMillis() / 1000.0;
            Random r = new Random(3);
            for (int i = 0; i < 46; i++) {
                double vel = 8 + r.nextDouble() * 16, fase = r.nextDouble() * 100;
                float px = (float) (r.nextDouble() * w + Math.sin(t * 0.8 + fase) * 10);
                float py = (float) (h - ((t * vel + fase * 13) % (h + 20)));
                float vida = 1f - Math.max(0, Math.min(1, (h - py) / (float) h));
                float tam = 1.5f + r.nextInt(3);
                g.setColor(new Color(r.nextBoolean() ? 0xFB923C : 0xFBBF24 | 0, false));
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.15f + 0.55f * vida));
                g.fill(new java.awt.geom.Ellipse2D.Float(px, py, tam, tam));
            }
            g.setComposite(AlphaComposite.SrcOver);
            g.setPaint(new GradientPaint(0, 0, new Color(251, 191, 36, 220), w, 0, new Color(249, 115, 22, 40)));
            g.fillRect(0, h - 2, w, 2);
            g.dispose();
        }
    }

    /** Borda de "cartão": fundo arredondado, contorno suave e título. */
    static Border cartao(String titulo) {
        return new CartaoBorder(titulo);
    }

    static class CartaoBorder extends javax.swing.border.AbstractBorder {
        private static final long serialVersionUID = 1L;
        private final String titulo;

        CartaoBorder(String titulo) {
            this.titulo = titulo;
        }

        @Override
        public Insets getBorderInsets(Component c, Insets in) {
            in.set(titulo == null || titulo.isEmpty() ? 18 : 44, 18, 16, 18);
            return in;
        }

        @Override
        public void paintBorder(Component c, Graphics g0, int x, int y, int w, int h) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int m = 6;
            java.awt.geom.RoundRectangle2D card = new java.awt.geom.RoundRectangle2D.Float(x + m, y + m,
                    w - 2 * m - 1, h - 2 * m - 1, 16, 16);
            g.setColor(COR_CARTAO);
            g.fill(card);
            g.setColor(COR_BORDA);
            g.draw(card);
            if (titulo != null && !titulo.isEmpty()) {
                g.setPaint(new GradientPaint(0, y + 15, CHAMA, 0, y + 29, BRASA));
                g.fillRoundRect(x + m + 14, y + m + 15, 4, 14, 4, 4);
                g.setFont(fonteBase().deriveFont(Font.BOLD, 13.5f));
                g.setColor(COR_TEXTO);
                g.drawString(titulo, x + m + 26, y + m + 27);
            }
            g.dispose();
        }

        @Override
        public boolean isBorderOpaque() {
            return false;
        }
    }

    /** Ícones simples desenhados (sem arquivos de imagem). */
    enum Icone implements Icon {
        PLAY, PARAR, SALVAR, SERVIDOR, MAPA, CONSOLE, JOGADORES, GRAFICO, MODS;

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }

        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.translate(x, y);
            Color cor = c instanceof Botao ? Color.WHITE : (c != null && c.isEnabled() ? BRASA_CLARA : COR_SUAVE);
            g.setColor(cor);
            g.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (this) {
                case PLAY:
                    g.fillPolygon(new int[]{4, 13, 4}, new int[]{2, 8, 14}, 3);
                    break;
                case PARAR:
                    g.fillRoundRect(3, 3, 10, 10, 3, 3);
                    break;
                case SALVAR:
                    g.drawRoundRect(2, 2, 12, 12, 3, 3);
                    g.fillRect(5, 2, 6, 4);
                    g.drawRect(5, 9, 6, 4);
                    break;
                case SERVIDOR:
                    g.drawRoundRect(2, 2, 12, 5, 3, 3);
                    g.drawRoundRect(2, 9, 12, 5, 3, 3);
                    g.fillOval(4, 4, 2, 2);
                    g.fillOval(4, 11, 2, 2);
                    break;
                case MAPA:
                    g.drawPolygon(new int[]{1, 5, 10, 15, 15, 10, 5, 1}, new int[]{3, 1, 3, 1, 13, 15, 13, 15}, 8);
                    g.drawLine(5, 1, 5, 13);
                    g.drawLine(10, 3, 10, 15);
                    break;
                case MODS:
                    g.drawPolygon(new int[]{8, 15, 8, 1}, new int[]{1, 4, 7, 4}, 4);
                    g.drawPolyline(new int[]{1, 1, 8, 15, 15}, new int[]{4, 12, 15, 12, 4}, 5);
                    g.drawLine(8, 7, 8, 15);
                    break;
                case GRAFICO:
                    g.drawPolyline(new int[]{1, 5, 8, 11, 15}, new int[]{12, 7, 10, 4, 6}, 5);
                    g.drawLine(1, 15, 15, 15);
                    break;
                case JOGADORES:
                    g.drawOval(4, 1, 7, 7);
                    g.drawArc(1, 9, 13, 11, 0, 180);
                    break;
                case CONSOLE:
                    g.drawRoundRect(1, 2, 14, 12, 3, 3);
                    g.drawPolyline(new int[]{4, 7, 4}, new int[]{6, 8, 10}, 3);
                    g.drawLine(8, 11, 12, 11);
                    break;
            }
            g.dispose();
        }
    }

    // ================================================================== Console: sugestões e histórico

    /** Comandos do Minecraft padrão (base). Os comandos dos mods são lidos do próprio servidor com "help". */
    private static final String[] COMANDOS_BASE = {
            "advancement (grant|revoke) <targets> (everything|only|from|through|until)", "attribute <target>",
            "ban <targets> [<reason>]", "ban-ip <target>", "banlist (ips|players)", "bossbar (add|get|list|remove|set)",
            "clear [<targets>]", "clone <begin> <end> <destination>", "damage <target> <amount>",
            "data (get|merge|modify|remove)", "datapack (disable|enable|list)", "debug (start|stop|function)",
            "defaultgamemode (survival|creative|adventure|spectator)", "deop <targets>",
            "difficulty (peaceful|easy|normal|hard)", "effect (clear|give) <targets>", "enchant <targets> <enchantment>",
            "execute (align|anchored|as|at|facing|if|in|positioned|rotated|run|store|summon|unless)",
            "experience (add|query|set) <targets>", "fill <from> <to> <block>", "forceload (add|query|remove)",
            "function <name>", "gamemode (survival|creative|adventure|spectator) [<target>]",
            "gamerule (keepInventory|doDaylightCycle|doWeatherCycle|doMobSpawning|doFireTick|mobGriefing|"
                    + "doImmediateRespawn|naturalRegeneration|playersSleepingPercentage|randomTickSpeed|"
                    + "showDeathMessages|doInsomnia|doPatrolSpawning|doTraderSpawning|announceAdvancements|"
                    + "commandBlockOutput|spawnRadius|maxEntityCramming|fallDamage|fireDamage|drowningDamage|"
                    + "doEntityDrops|doTileDrops|doMobLoot|reducedDebugInfo|sendCommandFeedback|"
                    + "spectatorsGenerateChunks|universalAnger|forgiveDeadPlayers|disableRaids) (true|false)",
            "give <targets> <item> [<count>]", "help [<command>]", "item (modify|replace)", "jfr (start|stop)",
            "kick <targets> [<reason>]", "kill [<targets>]", "list [uuids]", "locate (biome|poi|structure)",
            "loot (give|insert|replace|spawn)", "me <action>", "msg <targets> <message>",
            "op <targets>", "pardon <targets>", "pardon-ip <target>", "particle <name>", "perf (start|stop)",
            "place (feature|jigsaw|structure|template)", "playsound <sound>", "publish", "recipe (give|take) <targets>",
            "reload", "ride <target> (mount|dismount)", "save-all [flush]", "save-off", "save-on", "say <message>",
            "schedule (clear|function)", "scoreboard (objectives|players)", "seed", "setblock <pos> <block>",
            "setidletimeout <minutes>", "setworldspawn [<pos>]", "spawnpoint [<targets>]",
            "spectate [<target>] [<player>]", "spreadplayers <center>", "stop", "stopsound <targets>",
            "summon <entity> [<pos>]", "tag <targets> (add|list|remove)", "team (add|empty|join|leave|list|modify|remove)",
            "teammsg <message>", "teleport <targets> <location>", "tell <targets> <message>",
            "tellraw <targets> <message>", "time (add|query|set) (day|night|noon|midnight|daytime|gametime)",
            "title <targets> (actionbar|clear|reset|subtitle|times|title)", "tm <message>",
            "tp <targets> <location>", "trigger <objective>", "w <targets> <message>",
            "weather (clear|rain|thunder) [<duration>]", "whitelist (add|list|off|on|reload|remove)",
            "worldborder (add|center|damage|get|set|warning)", "xp (add|query|set) <targets>",
            "forge (tps|track|entity|generate|dimensions|mods|tags)"};
    private static final String[] SELETORES = {"@a", "@p", "@r", "@s", "@e"};
    private static final Pattern P_HELP = Pattern.compile("\\]: /([A-Za-z0-9_:.\\-]+)(.*)$");
    private static final File HISTORICO = new File(System.getProperty("user.home"),
            ".servidor-minecraft" + File.separator + "historico-comandos.txt");

    /** comando -> palavras fixas que ele aceita (ex.: gamemode -> survival, creative...). */
    private final Map<String, Set<String>> comandos = Collections.synchronizedMap(new TreeMap<>());
    private volatile long capturandoHelpAte;
    private final List<String> historico = new ArrayList<>();
    private int posHistorico = -1;
    private final DefaultListModel<String> sugModel = new DefaultListModel<>();
    private final JList<String> sugList = new JList<>(sugModel);
    private JPopupMenu sugPopup;
    private boolean aplicandoSugestao;

    private void registrarComando(String nome, String uso) {
        nome = nome.toLowerCase(Locale.ROOT);
        Set<String> palavras = comandos.computeIfAbsent(nome, k -> Collections.synchronizedSet(new TreeSet<>()));
        // palavras fixas: alternativas "(a|b|c)" e palavras soltas fora de <...> e [...]
        String limpo = uso.replaceAll("<[^>]*>", " ").replaceAll("[\\[\\]()|]", " ");
        for (String p : limpo.trim().split("\\s+")) {
            if (p.matches("[A-Za-z][A-Za-z0-9_\\-:.]*") && !p.equals("...")) palavras.add(p);
        }
    }

    private void montarSugestoes() {
        for (String c : COMANDOS_BASE) {
            int i = c.indexOf(' ');
            registrarComando(i < 0 ? c : c.substring(0, i), i < 0 ? "" : c.substring(i));
        }
        carregarHistorico();
        sugList.setFocusable(false);
        sugList.setFont(fonteMono(13f));
        sugList.setBackground(new Color(0x161B22));
        sugList.setForeground(COR_TEXTO);
        sugList.setSelectionBackground(new Color(0x9A3412));
        sugList.setSelectionForeground(Color.WHITE);
        sugList.setFixedCellHeight(24);
        sugList.setCellRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foco) {
                super.getListCellRendererComponent(l, v, i, sel, false);
                String s = String.valueOf(v);
                String t = comandoField.getText();
                boolean primeira = t.substring(0, Math.min(comandoField.getCaretPosition(), t.length()))
                        .indexOf(' ') < 0;
                String tipo = primeira ? "comando" : jogadores.contains(s) ? "jogador"
                        : s.startsWith("@") ? "seletor" : "opção";
                setText("<html><b>" + s + "</b>" + (tipo.isEmpty() ? "" : "&nbsp;&nbsp;<font color='#8b96a5'>"
                        + tipo + "</font>") + "</html>");
                setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
                return this;
            }
        });
        sugList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                int i = sugList.locationToIndex(e.getPoint());
                if (i >= 0) {
                    sugList.setSelectedIndex(i);
                    aceitarSugestao();
                }
            }
        });
        sugPopup = new JPopupMenu();
        sugPopup.setFocusable(false);
        sugPopup.setBorder(BorderFactory.createLineBorder(COR_BORDA));
        JScrollPane sp = new JScrollPane(sugList);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sugPopup.add(sp);

        comandoField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                SwingUtilities.invokeLater(() -> atualizarSugestoes());
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                SwingUtilities.invokeLater(() -> atualizarSugestoes());
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
            }
        });
        comandoField.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                if (sugPopup.isVisible()) sugPopup.setVisible(false);
            }
        });
        InputMap im = comandoField.getInputMap(JComponent.WHEN_FOCUSED);
        ActionMap am = comandoField.getActionMap();
        im.put(KeyStroke.getKeyStroke("UP"), "sug-cima");
        im.put(KeyStroke.getKeyStroke("DOWN"), "sug-baixo");
        im.put(KeyStroke.getKeyStroke("TAB"), "sug-aceitar");
        im.put(KeyStroke.getKeyStroke("ESCAPE"), "sug-fechar");
        comandoField.setFocusTraversalKeysEnabled(false);
        am.put("sug-cima", acao(() -> moverSugestao(-1)));
        am.put("sug-baixo", acao(() -> moverSugestao(1)));
        am.put("sug-aceitar", acao(() -> {
            if (sugPopup.isVisible()) aceitarSugestao();
            else atualizarSugestoes(true);
        }));
        am.put("sug-fechar", acao(() -> sugPopup.setVisible(false)));
        comandoField.setToolTipText("<html>Digite e use <b>Tab</b> ou clique para completar. "
                + "<b>↑/↓</b> escolhem a sugestão ou voltam no histórico. <b>Esc</b> fecha.</html>");
    }

    private static Action acao(Runnable r) {
        return new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                r.run();
            }
        };
    }

    private void atualizarSugestoes() {
        atualizarSugestoes(false);
    }

    /** Monta a lista do que pode vir na posição do cursor: comando, opção do comando, jogador ou seletor. */
    private void atualizarSugestoes(boolean forcar) {
        if (aplicandoSugestao || sugPopup == null) return;
        String t = comandoField.getText();
        int pos = Math.min(comandoField.getCaretPosition(), t.length());
        String antes = t.substring(0, pos);
        boolean barra = antes.startsWith("/");
        if (barra) antes = antes.substring(1);
        String[] partes = antes.split(" ", -1);
        String atual = partes[partes.length - 1].toLowerCase(Locale.ROOT);
        if (antes.isEmpty() && !forcar) {
            sugPopup.setVisible(false);
            return;
        }
        LinkedHashSet<String> res = new LinkedHashSet<>();
        if (partes.length == 1) {
            synchronized (comandos) {
                for (String c : comandos.keySet()) if (c.startsWith(atual)) res.add(c);
                if (atual.length() >= 2) for (String c : comandos.keySet()) if (c.contains(atual)) res.add(c);
            }
        } else {
            String cmd = partes[0].toLowerCase(Locale.ROOT);
            List<String> cand = new ArrayList<>();
            synchronized (jogadores) {
                cand.addAll(jogadores);
            }
            Set<String> pal = comandos.get(cmd);
            if (pal != null) synchronized (pal) {
                cand.addAll(pal);
            }
            if (cmd.equals("help")) synchronized (comandos) {
                cand.addAll(comandos.keySet());
            }
            cand.addAll(Arrays.asList(SELETORES));
            for (String c : cand) if (c.toLowerCase(Locale.ROOT).startsWith(atual)) res.add(c);
        }
        res.remove(atual.isEmpty() ? "\u0000" : partes[partes.length - 1]);
        sugModel.clear();
        int n = 0;
        for (String s : res) {
            if (n++ >= 60) break;
            sugModel.addElement(s);
        }
        if (sugModel.isEmpty() || !comandoField.isShowing()) {
            sugPopup.setVisible(false);
            return;
        }
        sugList.setSelectedIndex(0);
        int linhas = Math.min(8, sugModel.size());
        int largura = 280;
        FontMetrics fm = sugList.getFontMetrics(sugList.getFont());
        for (int i = 0; i < sugModel.size(); i++) largura = Math.max(largura, fm.stringWidth(sugModel.get(i)) + 120);
        largura = Math.min(largura, 520);
        Dimension d = new Dimension(largura, linhas * 24 + 4);
        sugList.setVisibleRowCount(linhas);
        sugPopup.setPopupSize(d);
        int x;
        try {
            int ini = t.lastIndexOf(' ', pos - 1) + 1;
            java.awt.geom.Rectangle2D r = comandoField.modelToView2D(ini);
            x = r == null ? 0 : (int) r.getX();
        } catch (Exception e) {
            x = 0;
        }
        sugPopup.show(comandoField, x, -d.height - 2);
        comandoField.requestFocusInWindow();
    }

    private void moverSugestao(int delta) {
        if (sugPopup != null && sugPopup.isVisible() && !sugModel.isEmpty()) {
            int i = Math.max(0, Math.min(sugModel.size() - 1, sugList.getSelectedIndex() + delta));
            sugList.setSelectedIndex(i);
            sugList.ensureIndexIsVisible(i);
            return;
        }
        // sem sugestões abertas: ↑ volta no histórico, ↓ avança
        if (historico.isEmpty()) return;
        if (posHistorico < 0) posHistorico = historico.size();
        posHistorico = Math.max(0, Math.min(historico.size(), posHistorico + delta));
        aplicandoSugestao = true;
        comandoField.setText(posHistorico >= historico.size() ? "" : historico.get(posHistorico));
        aplicandoSugestao = false;
    }

    private void aceitarSugestao() {
        String s = sugList.getSelectedValue();
        if (s == null) return;
        String t = comandoField.getText();
        int pos = Math.min(comandoField.getCaretPosition(), t.length());
        int ini = t.lastIndexOf(' ', pos - 1) + 1;
        if (ini == 0 && t.startsWith("/")) ini = 1;
        int fim = t.indexOf(' ', pos);
        if (fim < 0) fim = t.length();
        String novo = t.substring(0, ini) + s + " " + t.substring(fim).replaceFirst("^ ", "");
        aplicandoSugestao = true;
        comandoField.setText(novo);
        comandoField.setCaretPosition(Math.min(novo.length(), ini + s.length() + 1));
        aplicandoSugestao = false;
        sugPopup.setVisible(false);
        SwingUtilities.invokeLater(this::atualizarSugestoes);
    }

    private void guardarNoHistorico(String cmd) {
        historico.remove(cmd);
        historico.add(cmd);
        while (historico.size() > 100) historico.remove(0);
        posHistorico = -1;
        try {
            HISTORICO.getParentFile().mkdirs();
            Files.write(HISTORICO.toPath(), historico, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    private void carregarHistorico() {
        try {
            if (HISTORICO.isFile()) historico.addAll(Files.readAllLines(HISTORICO.toPath(), StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
    }

    /** Pede a lista de comandos ao servidor (inclui os dos mods) sem poluir o console. */
    private void lerComandosDoServidor() {
        capturandoHelpAte = System.currentTimeMillis() + 8000;
        enviar("help");
    }

    /** true = a linha era da lista de comandos capturada e não deve aparecer no console. */
    private boolean capturarHelp(String l) {
        if (System.currentTimeMillis() > capturandoHelpAte) return false;
        Matcher m = P_HELP.matcher(l);
        if (m.find()) {
            registrarComando(m.group(1), m.group(2));
            return true;
        }
        return l.contains("Showing help page");
    }

    // ================================================================== Seletor de Minecraft aberto

    private static final java.util.prefs.Preferences PREFS =
            java.util.prefs.Preferences.userRoot().node("mineserver");
    private volatile JDialog seletorAberto;

    /** Janela "Qual Minecraft você quer usar?": lista os jogos abertos e preenche tudo com um clique. */
    void abrirSeletor(boolean aoAbrirApp) {
        if (seletorAberto != null) {
            seletorAberto.toFront();
            return;
        }
        if (aoAbrirApp && !PREFS.getBoolean("seletor.abrir", true)) return;
        if (servidor != null) {
            toast("Pare o servidor para trocar o Minecraft.", AMARELO);
            return;
        }
        final JDialog dlg = new JDialog(this, "Escolher o Minecraft aberto", true);
        seletorAberto = dlg;
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel raiz = new JPanel(new BorderLayout());
        raiz.setBackground(COR_FUNDO);

        JPanel cab = new Cabecalho();
        cab.setLayout(new BorderLayout(14, 0));
        cab.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
        cab.add(new JLabel(new ImageIcon(iconeApp(42))), BorderLayout.WEST);
        JPanel tt = new JPanel(new GridLayout(2, 1));
        tt.setOpaque(false);
        JLabel t1 = new JLabel("Qual Minecraft você quer usar?");
        t1.setFont(fonteBase().deriveFont(Font.BOLD, 19f));
        t1.setForeground(Color.WHITE);
        JLabel t2 = new JLabel("Escolha o jogo aberto: a Fogueira copia a versão, o Forge, os mods e o Java dele.");
        t2.setForeground(COR_SUAVE);
        tt.add(t1);
        tt.add(t2);
        cab.add(tt, BorderLayout.CENTER);
        raiz.add(cab, BorderLayout.NORTH);

        final DefaultListModel<Deteccao> modelo = new DefaultListModel<>();
        final JList<Deteccao> lista = new JList<>(modelo);
        lista.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        lista.setBackground(COR_FUNDO);
        lista.setCellRenderer(new CartaoInstancia());
        JScrollPane sp = new JScrollPane(lista);
        sp.setBorder(BorderFactory.createEmptyBorder(10, 14, 6, 14));
        sp.getViewport().setBackground(COR_FUNDO);
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);

        final JLabel procurando = new JLabel("<html><div style='text-align:center'>"
                + "<b style='font-size:13px'>Procurando o Minecraft aberto...</b></div></html>", SwingConstants.CENTER);
        procurando.setForeground(COR_TEXTO);
        final JLabel vazio = new JLabel("<html><div style='text-align:center;width:420px'>"
                + "<b style='font-size:13px'>Nenhum Minecraft aberto encontrado</b><br><br>"
                + "Abra o jogo pelo launcher (CurseForge, Minecraft Launcher, Prism...). "
                + "Ele aparece aqui sozinho em alguns segundos.<br><br>"
                + "Se ele já está aberto e não apareceu, marque <b>Mostrar todos os programas abertos</b> "
                + "aqui embaixo e escolha o jogo na lista (costuma ser <b>javaw.exe</b>).<br><br>"
                + "<font color='#8b96a5'>Ou clique em <b>Configurar manualmente</b> "
                + "e escolha a versão, o Forge e a pasta de mods na aba Servidor.</font></div></html>",
                SwingConstants.CENTER);
        vazio.setForeground(COR_TEXTO);
        final CardLayout cartas = new CardLayout();
        final JPanel centro = new JPanel(cartas);
        centro.setBackground(COR_FUNDO);
        centro.add(procurando, "procurando");
        centro.add(vazio, "vazio");
        centro.add(sp, "lista");
        raiz.add(centro, BorderLayout.CENTER);

        JCheckBox sempre = new JCheckBox("Mostrar esta janela ao abrir a Fogueira",
                PREFS.getBoolean("seletor.abrir", true));
        sempre.setOpaque(false);
        sempre.addActionListener(e -> PREFS.putBoolean("seletor.abrir", sempre.isSelected()));
        final JCheckBox todos = new JCheckBox("Mostrar todos os programas abertos (escolher na mão)");
        todos.setOpaque(false);
        JPanel caixas = new JPanel(new GridLayout(2, 1, 0, 4));
        caixas.setOpaque(false);
        caixas.add(todos);
        caixas.add(sempre);
        JButton manual = new JButton("Configurar manualmente");
        JButton atualizar = new JButton("Atualizar");
        final JButton usar = new Botao("Usar este Minecraft", BRASA, Icone.PLAY);
        usar.setEnabled(false);
        JPanel botoes = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        botoes.setOpaque(false);
        botoes.add(manual);
        botoes.add(atualizar);
        botoes.add(usar);
        JPanel rodape = new JPanel(new BorderLayout());
        rodape.setBackground(COR_CARTAO);
        rodape.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, COR_BORDA),
                BorderFactory.createEmptyBorder(12, 16, 12, 16)));
        rodape.add(caixas, BorderLayout.WEST);
        rodape.add(botoes, BorderLayout.EAST);
        raiz.add(rodape, BorderLayout.SOUTH);

        Runnable escolher = () -> {
            Deteccao d = lista.getSelectedValue();
            if (d == null) return;
            if (!d.ehMinecraft) {
                ProcessoAberto pr = d.processo;
                if (!ehJava(pr)) {
                    JOptionPane.showMessageDialog(dlg, "\"" + d.instancia + "\" (" + pr.nome
                                    + ") não é o jogo, é outro programa.\n\n"
                                    + "O Minecraft aberto costuma aparecer como javaw.exe, com o título \"Minecraft...\" "
                                    + "ou o nome do modpack.\n"
                                    + "O launcher (CurseForge, Minecraft Launcher) não serve: precisa ser o jogo já aberto.",
                            "Esse não é o Minecraft", JOptionPane.INFORMATION_MESSAGE);
                    return;
                }
                if (pr.exe != null) javaField.setText(pr.exe.replaceFirst("(?i)javaw\\.exe$", "java.exe"));
                List<Deteccao> porLog = new ArrayList<>();
                try {
                    porLog = detectarPorLogs();
                } catch (Throwable ignored) {
                }
                if (!porLog.isEmpty()) {
                    Deteccao l = porLog.get(0);
                    if (pr.exe != null) l.java = javaField.getText();
                    escolhaFeita = true;
                    dlg.dispose();
                    aplicarDeteccao(l);
                    abas.setSelectedIndex(0);
                    toast("Pronto! Configurado pelo log do jogo: " + l.instancia + ".", VERDE);
                    return;
                }
                escolhaFeita = true;
                dlg.dispose();
                abas.setSelectedIndex(0);
                log("Programa Java escolhido (" + d.instancia + ", PID " + d.pid + "). Não consegui ler a versão "
                        + "nem o Forge dele" + (pr.cmd == null ? " (o Windows não liberou os detalhes)" : "") + ".");
                avisoDetalhesLimitados(pr.cmd == null);
                return;
            }
            escolhaFeita = true;
            dlg.dispose();
            aplicarDeteccao(d);
            abas.setSelectedIndex(0);
            if (d.parcial) {
                avisoDetalhesLimitados(true);
            } else {
                int nm = d.gameDir != null ? contarMods(new File(d.gameDir, "mods")) : -1;
                toast("Pronto! " + d.instancia + " (" + d.versao + (d.forge != null ? " + " + rotuloCarregador(d) : "")
                        + ")" + (nm > 0 ? " · " + nm + " mods" : "") + ".", VERDE);
            }
        };
        lista.addListSelectionListener(e -> usar.setEnabled(lista.getSelectedValue() != null));
        lista.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) escolher.run();
            }
        });
        usar.addActionListener(e -> escolher.run());
        manual.addActionListener(e -> {
            escolhaFeita = true;
            dlg.dispose();
            abas.setSelectedIndex(0);
            versaoBox.requestFocusInWindow();
            toast("Escolha a versão, o tipo e a pasta de mods na aba Servidor.", AZUL);
        });

        // busca agora e a cada 3 s enquanto a janela estiver aberta (o jogo aparece sozinho ao ser aberto)
        final boolean[] buscando = {false};
        final String[] ultimoErroMostrado = {null};
        final boolean[] diagMostrado = {false};
        final Runnable buscar = () -> {
            if (buscando[0]) return;
            buscando[0] = true;
            new Thread(() -> {
                List<Deteccao> ds;
                try {
                    ds = todos.isSelected() ? listarTodosProgramas() : detectarTodos();
                } catch (Throwable ex) {
                    ds = new ArrayList<>();
                    erroListagem = "Erro ao listar os programas: " + ex;
                }
                final List<Deteccao> res = ds;
                SwingUtilities.invokeLater(() -> {
                    buscando[0] = false;
                    Deteccao sel = lista.getSelectedValue();
                    long pidSel = sel != null ? sel.pid : -1;
                    boolean igual = res.size() == modelo.size();
                    for (int i = 0; igual && i < res.size(); i++) igual = res.get(i).pid == modelo.get(i).pid;
                    if (!igual) {
                        modelo.clear();
                        for (Deteccao d : res) modelo.addElement(d);
                        int idx = 0;
                        for (int i = 0; i < modelo.size(); i++) if (modelo.get(i).pid == pidSel) idx = i;
                        if (!modelo.isEmpty()) lista.setSelectedIndex(idx);
                    }
                    if (!diagMostrado[0]) {
                        diagMostrado[0] = true;
                        long nj = res.stream().filter(x -> x.processo != null && ehJava(x.processo)).count();
                        log("Busca do Minecraft: " + res.size() + " encontrado(s) (lista do " + fonteListagem
                                + ", " + nj + " programa(s) Java).");
                    }
                    String erro = erroListagem;
                    if (erro != null && !erro.equals(ultimoErroMostrado[0])) {
                        ultimoErroMostrado[0] = erro;
                        log(erro);
                    }
                    cartas.show(centro, res.isEmpty() ? "vazio" : "lista");
                });
            }, "procurar-minecraft").start();
        };
        todos.addActionListener(e -> {
            modelo.clear();
            cartas.show(centro, "procurando");
            buscar.run();
        });
        atualizar.addActionListener(e -> {
            cartas.show(centro, "procurando");
            buscar.run();
        });
        final javax.swing.Timer auto = new javax.swing.Timer(3000, e -> buscar.run());
        dlg.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                buscar.run();
                auto.start();
            }

            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                auto.stop();
                seletorAberto = null;
            }
        });
        dlg.getRootPane().registerKeyboardAction(e -> dlg.dispose(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dlg.getRootPane().setDefaultButton(usar);
        dlg.setContentPane(raiz);
        dlg.setSize(860, 540);
        dlg.setLocationRelativeTo(this);
        dlg.setVisible(true);
    }

    private static final Icon ICONE_MC = new ImageIcon(iconeApp(40));

    private static Icon iconeLetra(String nome) {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(40, 40,
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0x342A23));
        g.fillRoundRect(2, 2, 36, 36, 10, 10);
        String l = nome == null || nome.isBlank() ? "?" : nome.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 18));
        g.setColor(new Color(0xC9D1D9));
        FontMetrics fm = g.getFontMetrics();
        g.drawString(l, 20 - fm.stringWidth(l) / 2f, 20 + (fm.getAscent() - fm.getDescent()) / 2f);
        g.dispose();
        return new ImageIcon(img);
    }

    private void avisoDetalhesLimitados(boolean bloqueado) {
        JOptionPane.showMessageDialog(this,
                (bloqueado ? "O Windows não deixou a Fogueira ler os detalhes do jogo (versão do Forge e pasta dos mods).\n"
                        + "Isso costuma acontecer quando o jogo ou o launcher foi aberto como administrador.\n\n"
                        + "Para resolver, feche a Fogueira e abra de novo como administrador\n"
                        + "(botão direito no iniciar.bat > Executar como administrador).\n\n"
                        : "Não consegui ler a versão e o Forge desse programa.\n\n")
                        + "Ou complete na aba Servidor: versão do Minecraft, tipo Forge, versão do Forge e pasta de mods.\n"
                        + (javaField.getText().isBlank() ? "" : "O Java do jogo já foi colocado como Java do servidor."),
                "Faltam alguns detalhes", JOptionPane.INFORMATION_MESSAGE);
    }

    /** Cartão de uma instância aberta na lista do seletor. */
    class CartaoInstancia extends JPanel implements ListCellRenderer<Deteccao> {
        private static final long serialVersionUID = 1L;
        private final JLabel nome = new JLabel();
        private final JLabel detalhes = new JLabel();
        private final JLabel pasta = new JLabel();
        private final JLabel icone = new JLabel();
        private boolean selecionado;

        CartaoInstancia() {
            super(new BorderLayout(14, 0));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(14, 18, 14, 18));
            pasta.setMinimumSize(new Dimension(10, 10));
            add(icone, BorderLayout.WEST);
            JPanel txt = new JPanel(new GridLayout(3, 1, 0, 2));
            txt.setOpaque(false);
            nome.setFont(fonteBase().deriveFont(Font.BOLD, 15f));
            nome.setForeground(Color.WHITE);
            detalhes.setForeground(new Color(0xC9D1D9));
            pasta.setForeground(COR_SUAVE);
            pasta.setFont(fonteBase().deriveFont(11.5f));
            txt.add(nome);
            txt.add(detalhes);
            txt.add(pasta);
            add(txt, BorderLayout.CENTER);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(200, super.getPreferredSize().height);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Deteccao> l, Deteccao d, int i, boolean sel,
                                                      boolean foco) {
            selecionado = sel;
            nome.setText(d.instancia);
            boolean java = d.processo != null && ehJava(d.processo);
            icone.setIcon(d.ehMinecraft || java ? ICONE_MC : iconeLetra(d.instancia));
            if (!d.ehMinecraft) {
                ProcessoAberto pr = d.processo;
                detalhes.setText(pr.nome + "   ·   PID " + pr.pid
                        + (d.memoriaUso != null ? "   ·   usando " + d.memoriaUso : "")
                        + (java ? "   ·   programa Java: pode ser o jogo" : ""));
                pasta.setText(pr.exe != null ? pr.exe : java ? "Escolha este se for o que usa mais memória" : "");
                return this;
            }
            if (d.parcial) {
                detalhes.setText("Minecraft " + (d.versao.isEmpty() ? "" : d.versao + "   ·   ")
                        + "achado pelo título da janela (sem detalhes de Forge e mods)");
                pasta.setText(d.java != null ? d.java : "");
                return this;
            }
            List<String> info = new ArrayList<>();
            info.add("Minecraft " + d.versao);
            info.add(d.forge != null ? rotuloCarregador(d) : d.modificado ? "outro carregador" : "sem mods");
            if (d.mods >= 0 && d.forge != null) info.add(d.mods + " mods");
            if (d.java != null) {
                String v = versaoJava(d.java);
                info.add(v != null ? "Java " + v : "Java do jogo");
            }
            if (d.memoria != null) info.add(d.memoria + " de RAM");
            if (d.memoriaUso != null) info.add("usando " + d.memoriaUso);
            if (d.peloLog) info.add("achado pelo log do jogo");
            if (d.inicioMs > 0) {
                long min = (System.currentTimeMillis() - d.inicioMs) / 60000;
                info.add(min < 1 ? "aberto agora" : "aberto há " + min + " min");
            }
            detalhes.setText(String.join("   ·   ", info));
            pasta.setText(d.gameDir != null ? d.gameDir : "");
            return this;
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(selecionado ? new Color(0x2E1A0E) : COR_CARTAO);
            g.fillRoundRect(2, 4, getWidth() - 4, getHeight() - 8, 16, 16);
            g.setStroke(new BasicStroke(selecionado ? 2f : 1f));
            g.setColor(selecionado ? BRASA_CLARA : COR_BORDA);
            g.drawRoundRect(2, 4, getWidth() - 5, getHeight() - 9, 16, 16);
            g.dispose();
        }
    }

    private static final Map<String, String> CACHE_JAVA = new HashMap<>();

    /** Versão principal do Java (17, 21...) olhando o arquivo "release" da instalação, sem executar nada. */
    static String versaoJava(String exe) {
        synchronized (CACHE_JAVA) {
            if (CACHE_JAVA.containsKey(exe)) return CACHE_JAVA.get(exe);
        }
        String v = null;
        try {
            File bin = new File(exe).getParentFile();
            File rel = bin != null && bin.getParentFile() != null ? new File(bin.getParentFile(), "release") : null;
            if (rel != null && rel.isFile()) {
                Matcher m = Pattern.compile("JAVA_VERSION=\"(?:1\\.)?(\\d+)")
                        .matcher(new String(Files.readAllBytes(rel.toPath()), StandardCharsets.UTF_8));
                if (m.find()) v = m.group(1);
            }
        } catch (Exception ignored) {
        }
        synchronized (CACHE_JAVA) {
            CACHE_JAVA.put(exe, v);
        }
        return v;
    }

    // ================================================================== Bedrock (Geyser + Floodgate em Paper)

    private final JCheckBox bedrockChk = new JCheckBox(
            "Liberar Bedrock (celular, console, Windows) com Geyser + Floodgate");
    private final JTextField bedrockField = campo();
    private volatile boolean bedrockAtivo;
    private volatile int portaBedrock = 19132;
    private static final String UA = "Fogueira/" + VERSAO_APP + " (personal game server launcher)";
    private static final Pattern P_GEYSER_PORTA = Pattern.compile("Started Geyser on [^\\s]*?:(\\d+)");

    /** Bedrock exige servidor Paper 1.20.5 ou mais novo (é onde o Geyser-Spigot roda). */
    static boolean versaoAceitaBedrock(String v) {
        int[] a = numeros(v), b = {1, 20, 5};
        if (a.length == 0) return false;
        for (int i = 0; i < 3; i++) {
            int x = i < a.length ? a[i] : 0;
            if (x != b[i]) return x > b[i];
        }
        return true;
    }

    private static int[] numeros(String v) {
        Matcher m = Pattern.compile("^(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?").matcher(v == null ? "" : v.trim());
        if (!m.find()) return new int[0];
        int[] r = new int[3];
        for (int i = 0; i < 3; i++) r[i] = m.group(i + 1) != null ? Integer.parseInt(m.group(i + 1)) : 0;
        return r;
    }

    private void atualizarBedrockUi() {
        boolean forge = tipo() == 1;
        bedrockChk.setEnabled(!forge && servidor == null);
        bedrockChk.setToolTipText(tipo() >= 2
                ? "<html>O app instala o Geyser e o Floodgate como mods (" + NOMES_CARREGADOR[tipo()] + ").<br>"
                + "Só funciona na versão do Minecraft que o Geyser suporta (normalmente a mais nova).<br>"
                + "Mods que adicionam blocos e itens novos podem não aparecer direito para quem joga no Bedrock.</html>"
                : forge
                ? "<html>Bedrock não funciona em servidor com Forge: o Geyser não tem versão para Forge.<br>"
                + "Use um loadout Vanilla, NeoForge ou Fabric para liberar Bedrock.</html>"
                : "<html>O servidor roda em Paper (compatível com o Vanilla) e o app instala Geyser, Floodgate e "
                + "ViaVersion.<br>Quem joga no celular, console ou Windows (Bedrock) entra pelo IP e pela porta "
                + "Bedrock (UDP 19132).<br>Precisa de Minecraft 1.20.5 ou mais novo.</html>");
    }

    // ---- JSON simples (objetos, listas, textos, números)

    static Object lerJson(String s) {
        int[] pos = {0};
        return valorJson(s, pos);
    }

    private static void espacos(String s, int[] p) {
        while (p[0] < s.length() && Character.isWhitespace(s.charAt(p[0]))) p[0]++;
    }

    private static Object valorJson(String s, int[] p) {
        espacos(s, p);
        if (p[0] >= s.length()) return null;
        char c = s.charAt(p[0]);
        if (c == '{') {
            Map<String, Object> m = new LinkedHashMap<>();
            p[0]++;
            while (true) {
                espacos(s, p);
                if (p[0] >= s.length()) return m;
                if (s.charAt(p[0]) == '}') {
                    p[0]++;
                    return m;
                }
                if (s.charAt(p[0]) == ',') {
                    p[0]++;
                    continue;
                }
                String k = String.valueOf(valorJson(s, p));
                espacos(s, p);
                if (p[0] < s.length() && s.charAt(p[0]) == ':') p[0]++;
                m.put(k, valorJson(s, p));
            }
        }
        if (c == '[') {
            List<Object> l = new ArrayList<>();
            p[0]++;
            while (true) {
                espacos(s, p);
                if (p[0] >= s.length()) return l;
                if (s.charAt(p[0]) == ']') {
                    p[0]++;
                    return l;
                }
                if (s.charAt(p[0]) == ',') {
                    p[0]++;
                    continue;
                }
                l.add(valorJson(s, p));
            }
        }
        if (c == '"') {
            StringBuilder sb = new StringBuilder();
            p[0]++;
            while (p[0] < s.length()) {
                char d = s.charAt(p[0]);
                if (d == '\\' && p[0] + 1 < s.length()) {
                    char e = s.charAt(p[0] + 1);
                    if (e == 'u' && p[0] + 5 < s.length()) {
                        sb.append((char) Integer.parseInt(s.substring(p[0] + 2, p[0] + 6), 16));
                        p[0] += 6;
                        continue;
                    }
                    sb.append(e == 'n' ? '\n' : e == 't' ? '\t' : e);
                    p[0] += 2;
                    continue;
                }
                p[0]++;
                if (d == '"') break;
                sb.append(d);
            }
            return sb.toString();
        }
        int ini = p[0];
        while (p[0] < s.length() && ",}] \t\r\n".indexOf(s.charAt(p[0])) < 0) p[0]++;
        String v = s.substring(ini, p[0]);
        return v.equals("null") ? null : v;
    }

    @SuppressWarnings("unchecked")
    private static Object caminhoJson(Object o, String... chaves) {
        for (String k : chaves) {
            if (!(o instanceof Map)) return null;
            o = ((Map<String, Object>) o).get(k);
        }
        return o;
    }

    private String baixarTextoUa(String url) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).header("User-Agent", UA)
                .timeout(Duration.ofSeconds(40)).build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) throw new IOException("HTTP " + r.statusCode() + " em " + url);
        return r.body();
    }

    private void baixarArquivo(String url, File destino) throws Exception {
        File tmp = new File(destino.getPath() + ".part");
        destino.getParentFile().mkdirs();
        HttpResponse<Path> r = http.send(HttpRequest.newBuilder(URI.create(url)).header("User-Agent", UA)
                .timeout(Duration.ofMinutes(5)).build(), HttpResponse.BodyHandlers.ofFile(tmp.toPath()));
        if (r.statusCode() / 100 != 2) {
            tmp.delete();
            throw new IOException("Falha no download (HTTP " + r.statusCode() + "): " + url);
        }
        Files.move(tmp.toPath(), destino.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** Baixa (ou reaproveita) o Paper da versão pedida. */
    @SuppressWarnings("unchecked")
    private File prepararPaper(File dir, String versao) throws Exception {
        File jar = new File(dir, "paper.jar");
        File info = new File(dir, "paper.build");
        log("Procurando o Paper para o Minecraft " + versao + "...");
        Object builds;
        try {
            builds = lerJson(baixarTextoUa("https://fill.papermc.io/v3/projects/paper/versions/" + versao + "/builds"));
        } catch (Exception e) {
            if (jar.isFile()) {
                log("Não consegui consultar o Paper (" + e.getMessage() + "). Usando o paper.jar que já está baixado.");
                return jar;
            }
            throw new IOException("Não consegui achar o Paper para o Minecraft " + versao + " (" + e.getMessage()
                    + ").\nConfira a versão e a internet. O Paper pode ainda não ter saído para versões muito novas.");
        }
        if (!(builds instanceof List) || ((List<Object>) builds).isEmpty()) {
            throw new IOException("O Paper ainda não tem servidor para o Minecraft " + versao + ".");
        }
        Object escolhido = null;
        for (Object b : (List<Object>) builds) {
            if ("STABLE".equals(caminhoJson(b, "channel"))) {
                escolhido = b;
                break;
            }
        }
        if (escolhido == null) {
            escolhido = ((List<Object>) builds).get(0);
            log("Aviso: o Paper " + versao + " ainda não tem versão estável; usando a mais recente ("
                    + caminhoJson(escolhido, "channel") + ").");
        }
        String id = String.valueOf(caminhoJson(escolhido, "id"));
        String url = (String) caminhoJson(escolhido, "downloads", "server:default", "url");
        String hash = (String) caminhoJson(escolhido, "downloads", "server:default", "checksums", "sha256");
        if (url == null) throw new IOException("Resposta inesperada do Paper (sem link de download).");
        String atual = info.isFile() ? new String(Files.readAllBytes(info.toPath()), StandardCharsets.UTF_8).trim() : "";
        if (jar.isFile() && atual.equals(versao + "#" + id)) {
            log("Paper " + versao + " (build " + id + ") já baixado.");
            return jar;
        }
        log("Baixando o Paper " + versao + " (build " + id + ")...");
        baixarArquivo(url, jar);
        if (hash != null && !sha256(jar).equalsIgnoreCase(hash)) {
            jar.delete();
            throw new IOException("O Paper baixado está corrompido (SHA-256 não confere). Tente de novo.");
        }
        Files.write(info.toPath(), (versao + "#" + id).getBytes(StandardCharsets.UTF_8));
        log("Paper pronto.");
        return jar;
    }

    /** Instala/atualiza Geyser, Floodgate e ViaVersion na pasta plugins (atualiza se tiver mais de 2 dias). */
    @SuppressWarnings("unchecked")
    private void instalarGeyser(File dir) throws Exception {
        File plugins = new File(dir, "plugins");
        plugins.mkdirs();
        long limite = System.currentTimeMillis() - 2L * 24 * 3600 * 1000;
        String[][] itens = {
                {"Geyser", "Geyser-Spigot.jar",
                        "https://download.geysermc.org/v2/projects/geyser/versions/latest/builds/latest/downloads/spigot"},
                {"Floodgate", "floodgate-spigot.jar",
                        "https://download.geysermc.org/v2/projects/floodgate/versions/latest/builds/latest/downloads/spigot"}};
        for (String[] it : itens) {
            File f = new File(plugins, it[1]);
            if (f.isFile() && f.lastModified() > limite) continue;
            try {
                log("Baixando o " + it[0] + "...");
                baixarArquivo(it[2], f);
            } catch (Exception e) {
                if (!f.isFile()) throw new IOException("Não consegui baixar o " + it[0] + ": " + e.getMessage());
                log("Não consegui atualizar o " + it[0] + " (" + e.getMessage() + "); usando o que já está lá.");
            }
        }
        // ViaVersion: o Geyser se apresenta como a versão mais nova do Java; o ViaVersion deixa o servidor aceitar.
        File via = new File(plugins, "ViaVersion.jar");
        if (!via.isFile() || via.lastModified() <= limite) {
            try {
                log("Baixando o ViaVersion...");
                Object vs = lerJson(baixarTextoUa("https://api.modrinth.com/v2/project/viaversion/version"
                        + "?loaders=%5B%22paper%22%5D"));
                String url = null;
                if (vs instanceof List && !((List<Object>) vs).isEmpty()) {
                    Object files = caminhoJson(((List<Object>) vs).get(0), "files");
                    if (files instanceof List) {
                        for (Object fo : (List<Object>) files) {
                            Object u = caminhoJson(fo, "url");
                            if (u != null && (url == null || "true".equals(String.valueOf(caminhoJson(fo, "primary")))))
                                url = String.valueOf(u);
                        }
                    }
                }
                if (url == null) throw new IOException("lista de versões vazia");
                baixarArquivo(url, via);
            } catch (Exception e) {
                if (!via.isFile()) log("Aviso: não consegui baixar o ViaVersion (" + e.getMessage()
                        + "). Se o Bedrock não conseguir entrar, atualize o loadout para a versão mais nova do Minecraft.");
            }
        }
        ajustarConfigGeyser(dir);
        log("Bedrock liberado: Geyser + Floodgate instalados.");
    }

    /** Usa Floodgate (Bedrock entra sem conta Java). Devolve true se mudou algo. */
    private boolean ajustarConfigGeyser(File dir) {
        File cfg = new File(dir, "plugins/Geyser-Spigot/config.yml");
        for (String alt : new String[]{"config/Geyser-NeoForge/config.yml", "config/Geyser-Fabric/config.yml"}) {
            if (!cfg.isFile()) cfg = new File(dir, alt);
        }
        if (!cfg.isFile()) return false;
        try {
            String t = new String(Files.readAllBytes(cfg.toPath()), StandardCharsets.UTF_8);
            String n = t.replaceAll("(?m)^(\\s*)auth-type:\\s*\\S+", "$1auth-type: floodgate");
            Matcher m = Pattern.compile("(?ms)^bedrock:.*?^\\s+port:\\s*(\\d+)").matcher(n);
            if (m.find()) portaBedrock = Integer.parseInt(m.group(1));
            if (!n.equals(t)) {
                Files.write(cfg.toPath(), n.getBytes(StandardCharsets.UTF_8));
                return true;
            }
        } catch (Exception e) {
            log("Não consegui ajustar a configuração do Geyser: " + e.getMessage());
        }
        return false;
    }

    private void liberarFirewallUdp(int porta) {
        if (!ehWindows()) return;
        try {
            Process pr = new ProcessBuilder("netsh", "advfirewall", "firewall", "add", "rule",
                    "name=MineServer-Bedrock-" + porta, "dir=in", "action=allow", "protocol=UDP",
                    "localport=" + porta).redirectErrorStream(true).start();
            pr.getOutputStream().close();
            pr.getInputStream().readAllBytes();
            if (pr.waitFor() == 0) log("Firewall do Windows: porta Bedrock " + porta + " (UDP) liberada.");
        } catch (Exception ignored) {
        }
    }

    // ================================================================== Monitor de desempenho

    private static final int AMOSTRAS = 120; // 120 x 5 s = 10 minutos
    private final List<double[]> amostras = Collections.synchronizedList(new ArrayList<>()); // {tps, ramMb, cpu}
    private final JLabel desempenhoChip = new Chip("TPS --  ·  RAM --  ·  CPU --");
    private volatile double tpsAtual = -1, msptAtual = -1;
    private volatile long ultimaConsultaTps;
    private volatile long ultimaConsultaLista;
    private volatile boolean listaRespondeu;
    private volatile boolean tpsSemSuporte;
    private volatile int falhasTps;
    private volatile int tipoServAtual;
    private volatile String versaoServAtual = "";
    private volatile int xmxAtual;
    private javax.swing.Timer monitorTimer;
    private int ticksMonitor;
    private long cpuAntNs = -1, cpuAntMs;
    private long ultimoAvisoLag;
    private int tpsBaixoSeguidos;
    private final DefaultListModel<String> avisosModel = new DefaultListModel<>();
    private final JLabel tpsGrande = new JLabel("--"), ramGrande = new JLabel("--"), cpuGrande = new JLabel("--");
    private final JLabel estadoDesempenho = new JLabel(" ");
    private Grafico grafTps, grafRam, grafCpu;
    private static final Pattern P_ATRASO = Pattern.compile("Can't keep up!.*?Running (\\d+)ms or (\\d+) ticks behind");

    private JComponent montarAbaDesempenho() {
        grafTps = new Grafico(0, 20, VERDE, "TPS");
        grafRam = new Grafico(1, 0, AZUL, "MB");
        grafCpu = new Grafico(2, 100, AMARELO, "%");
        JPanel linha = new JPanel(new GridLayout(1, 3, 10, 0));
        linha.setOpaque(false);
        linha.add(cartaoMedida("TPS (velocidade do jogo)", tpsGrande,
                "20 é perfeito. Abaixo de 15 o jogo começa a travar (blocos e mobs lentos).", grafTps));
        linha.add(cartaoMedida("RAM do servidor", ramGrande,
                "Memória que o servidor está usando, comparada com o limite do campo Memória.", grafRam));
        linha.add(cartaoMedida("CPU do servidor", cpuGrande,
                "Quanto do processador do PC o servidor está usando.", grafCpu));

        JList<String> avisos = new JList<>(avisosModel);
        avisos.setVisibleRowCount(5);
        JScrollPane sa = new JScrollPane(avisos);
        sa.setPreferredSize(new Dimension(400, 110));
        JPanel cartaoAvisos = new JPanel(new BorderLayout(0, 6));
        cartaoAvisos.setBorder(cartao("Avisos de lag"));
        estadoDesempenho.setFont(estadoDesempenho.getFont().deriveFont(Font.BOLD));
        cartaoAvisos.add(estadoDesempenho, BorderLayout.NORTH);
        cartaoAvisos.add(sa, BorderLayout.CENTER);
        cartaoAvisos.add(new JLabel("<html><div style='width:620px'><font color='#8b96a5'>Se travar: aumente a Memória "
                + "(aba Servidor), diminua a distância de visão (view-distance no server.properties), evite muitos "
                + "jogadores explorando longe ao mesmo tempo e feche programas pesados no PC.</font></div></html>"),
                BorderLayout.SOUTH);

        JPanel tudo = new JPanel(new BorderLayout(0, 8));
        tudo.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        tudo.add(linha, BorderLayout.NORTH);
        tudo.add(cartaoAvisos, BorderLayout.CENTER);
        atualizarEstadoDesempenho();
        return tudo;
    }

    private JPanel cartaoMedida(String titulo, JLabel grande, String dica, Grafico g) {
        JPanel p = new JPanel(new BorderLayout(0, 4));
        p.setBorder(cartao(titulo));
        p.setToolTipText(dica);
        grande.setFont(fonteBase().deriveFont(Font.BOLD, 26f));
        grande.setForeground(Color.WHITE);
        p.add(grande, BorderLayout.NORTH);
        g.setPreferredSize(new Dimension(200, 110));
        p.add(g, BorderLayout.CENTER);
        return p;
    }

    /** Liga o monitor quando o servidor fica online. */
    private void iniciarMonitor() {
        pararMonitor();
        synchronized (amostras) {
            amostras.clear();
        }
        tpsAtual = -1;
        msptAtual = -1;
        tpsSemSuporte = comandoTps() == null;
        falhasTps = 0;
        cpuAntNs = -1;
        tpsBaixoSeguidos = 0;
        ticksMonitor = 0;
        monitorTimer = new javax.swing.Timer(5000, e -> new Thread(this::coletarAmostra, "monitor").start());
        monitorTimer.setInitialDelay(1500);
        monitorTimer.start();
    }

    private void pararMonitor() {
        if (monitorTimer != null) monitorTimer.stop();
        monitorTimer = null;
        desempenhoChip.setText("TPS --  ·  RAM --  ·  CPU --");
        desempenhoChip.setForeground(new Color(0xC9D1D9));
        tpsGrande.setText("--");
        ramGrande.setText("--");
        cpuGrande.setText("--");
        atualizarEstadoDesempenho();
    }

    /** Comando que mostra o TPS neste tipo de servidor (null se não tiver). */
    private String comandoTps() {
        if (tipoServAtual == 1) return "forge tps";
        if (tipoServAtual == 2) return "neoforge tps";
        int[] n = numeros(versaoServAtual);
        if (n.length == 0) return null;
        boolean novo = n[0] > 1 || (n[0] == 1 && (n[1] > 20 || (n[1] == 20 && n[2] >= 3)));
        return novo ? "tick query" : null;
    }

    private void coletarAmostra() {
        Process p = servidor;
        if (p == null || !p.isAlive()) return;
        // CPU: tempo de processador gasto pelo servidor desde a última amostra
        double cpu = -1;
        try {
            Optional<Duration> d = p.toHandle().info().totalCpuDuration();
            long agora = System.currentTimeMillis();
            if (d.isPresent()) {
                long ns = d.get().toNanos();
                if (cpuAntNs >= 0 && agora > cpuAntMs) {
                    cpu = (ns - cpuAntNs) / 1e6 / (agora - cpuAntMs) / Runtime.getRuntime().availableProcessors() * 100;
                    cpu = Math.max(0, Math.min(100, cpu));
                }
                cpuAntNs = ns;
                cpuAntMs = agora;
            }
        } catch (Throwable ignored) {
        }
        double ram = memoriaProcessoMb(p.pid());
        if (++ticksMonitor % 3 == 1 && online && !tpsSemSuporte) {
            String c = comandoTps();
            if (c != null) {
                ultimaConsultaTps = System.currentTimeMillis();
                enviar(c);
            }
        }
        if (ticksMonitor % 3 == 2 && online) {
            ultimaConsultaLista = System.currentTimeMillis();
            enviar(comandoLista());
        }
        double[] a = {tpsAtual, ram, cpu};
        synchronized (amostras) {
            amostras.add(a);
            while (amostras.size() > AMOSTRAS) amostras.remove(0);
        }
        SwingUtilities.invokeLater(() -> mostrarAmostra(a));
    }

    /** Memória (RSS / conjunto de trabalho) de um processo, em MB. -1 se não der para ler. */
    static double memoriaProcessoMb(long pid) {
        try {
            if (ehWindows()) {
                String s = rodarComTimeout(Arrays.asList("tasklist", "/fi", "PID eq " + pid, "/fo", "csv", "/nh"), 8,
                        charsetConsole(), null);
                if (s == null) return -1;
                for (String l : s.split("\\r?\\n")) {
                    List<String> c = camposCsv(l);
                    if (c.size() >= 5 && c.get(1).trim().equals(String.valueOf(pid))) {
                        String num = c.get(4).replaceAll("[^0-9]", "");
                        if (!num.isEmpty()) return Long.parseLong(num) / 1024.0;
                    }
                }
                return -1;
            }
            File st = new File("/proc/" + pid + "/status");
            if (st.isFile()) {
                for (String l : Files.readAllLines(st.toPath())) {
                    if (l.startsWith("VmRSS:")) return Long.parseLong(l.replaceAll("[^0-9]", "")) / 1024.0;
                }
            }
            String s = rodarComTimeout(Arrays.asList("ps", "-o", "rss=", "-p", String.valueOf(pid)), 8,
                    StandardCharsets.UTF_8, null);
            if (s != null && !s.isBlank()) return Long.parseLong(s.trim()) / 1024.0;
        } catch (Throwable ignored) {
        }
        return -1;
    }

    static List<String> camposCsv(String linha) {
        List<String> r = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean aspas = false;
        for (char ch : linha.toCharArray()) {
            if (ch == '"') aspas = !aspas;
            else if (ch == ',' && !aspas) {
                r.add(sb.toString());
                sb.setLength(0);
            } else sb.append(ch);
        }
        r.add(sb.toString());
        return r;
    }

    private static String fmt(double v, int casas) {
        return String.format(Locale.ROOT, "%." + casas + "f", v).replace('.', ',');
    }

    private static String fmtRam(double mb) {
        return mb >= 1024 ? fmt(mb / 1024, 1) + " GB" : Math.round(mb) + " MB";
    }

    private void mostrarAmostra(double[] a) {
        double tps = a[0], ram = a[1], cpu = a[2];
        tpsGrande.setText(tps < 0 ? (tpsSemSuporte ? "n/d" : "...") : fmt(tps, 1));
        tpsGrande.setForeground(tps < 0 ? Color.WHITE : tps >= 18 ? VERDE : tps >= 15 ? AMARELO : VERMELHO);
        tpsGrande.setToolTipText(tpsSemSuporte ? "Esta versão do Minecraft não tem comando para medir o TPS. "
                + "Os avisos de lag ainda funcionam." : msptAtual >= 0 ? fmt(msptAtual, 1) + " ms por tick" : null);
        ramGrande.setText(ram < 0 ? "--" : fmtRam(ram) + (xmxAtual > 0 ? "  de " + fmtRam(xmxAtual) : ""));
        cpuGrande.setText(cpu < 0 ? "--" : Math.round(cpu) + "%");
        grafRam.max = Math.max(xmxAtual * 1.15, ram);
        desempenhoChip.setText("TPS " + (tps < 0 ? "--" : fmt(tps, 1)) + "  ·  RAM " + (ram < 0 ? "--" : fmtRam(ram))
                + "  ·  CPU " + (cpu < 0 ? "--" : Math.round(cpu) + "%"));
        desempenhoChip.setForeground(tps >= 0 && tps < 15 ? new Color(0xFCA5A5)
                : tps >= 0 && tps < 18 ? new Color(0xFCD34D) : new Color(0xC9D1D9));
        grafTps.repaint();
        grafRam.repaint();
        grafCpu.repaint();
        if (tps >= 0 && tps < 15) {
            if (++tpsBaixoSeguidos >= 2) avisarLag("TPS baixo: " + fmt(tps, 1) + " (o normal é 20)");
        } else {
            tpsBaixoSeguidos = 0;
        }
        if (ram > 0 && xmxAtual > 0 && ram > xmxAtual * 1.25 && ramTotalMb() > 0
                && ram > ramTotalMb() * 0.85) {
            avisarLag("O servidor está usando quase toda a RAM do PC (" + fmtRam(ram) + ")");
        }
        atualizarEstadoDesempenho();
    }

    private void avisarLag(String motivo) {
        String hora = new SimpleDateFormat("HH:mm:ss").format(new Date());
        avisosModel.add(0, hora + "  —  " + motivo);
        while (avisosModel.size() > 50) avisosModel.remove(avisosModel.size() - 1);
        long agora = System.currentTimeMillis();
        if (agora - ultimoAvisoLag > 180_000) {
            ultimoAvisoLag = agora;
            toast("O servidor está travando: " + motivo + ". Veja a aba Desempenho.", AMARELO);
            log("AVISO DE LAG: " + motivo + ". Dicas na aba Desempenho.");
        }
        atualizarEstadoDesempenho();
    }

    private void atualizarEstadoDesempenho() {
        if (monitorTimer == null) {
            estadoDesempenho.setText("O monitor liga quando o servidor fica online.");
            estadoDesempenho.setForeground(COR_SUAVE);
        } else if (System.currentTimeMillis() - ultimoAvisoLag < 120_000) {
            estadoDesempenho.setText("Travando agora");
            estadoDesempenho.setForeground(VERMELHO);
        } else {
            estadoDesempenho.setText("Tudo certo");
            estadoDesempenho.setForeground(VERDE);
        }
    }

    /** Esconde do console as respostas do comando de TPS que o próprio monitor mandou. Devolve true se escondeu. */
    private boolean capturarMonitor(String l) {
        if (System.currentTimeMillis() - ultimaConsultaTps > 3000) return false;
        String s = l.replaceAll("§.", "");
        if (s.contains("Unknown or incomplete command") || s.contains("<--[HERE]") || s.contains("Unknown command")
                || s.contains("Incorrect argument")) {
            if (++falhasTps >= 2) tpsSemSuporte = true;
            return true;
        }
        Matcher m = Pattern.compile("Average time per tick: ([0-9.,]+)\\s*ms").matcher(s);
        if (m.find()) {
            registrarMspt(Double.parseDouble(m.group(1).replace(',', '.')), -1);
            return true;
        }
        if (s.contains("Mean tick time") || (s.contains("Overall") && s.contains("TPS"))) {
            if (s.contains("Overall")) {
                Matcher t1 = Pattern.compile("TPS:?\\s*([0-9]+[.,]?[0-9]*)").matcher(s);
                Matcher t2 = Pattern.compile("([0-9]+[.,]?[0-9]*)\\s*TPS").matcher(s);
                Matcher ms = Pattern.compile("([0-9]+[.,]?[0-9]*)\\s*ms").matcher(s);
                double tps = t1.find() ? num(t1.group(1)) : t2.find() ? num(t2.group(1)) : -1;
                registrarMspt(ms.find() ? num(ms.group(1)) : -1, tps);
            }
            return true;
        }
        if (P_TPS_DIMENSAO.matcher(s).find()) return true; // uma linha por dimensão no "neoforge tps"
        return s.contains("The game is running") || s.contains("Target tick rate") || s.contains("Percentiles:")
                || s.contains("The game is frozen") || s.contains("is sprinting");
    }

    private static final Pattern P_TPS_DIMENSAO =
            Pattern.compile(": [0-9.,]+ TPS \\([0-9.,]+ ms/tick\\)\\s*$");

    private static double num(String s) {
        return Double.parseDouble(s.replace(',', '.'));
    }

    private void registrarMspt(double mspt, double tps) {
        falhasTps = 0;
        if (mspt >= 0) msptAtual = mspt;
        if (tps < 0 && mspt > 0) tps = Math.min(20, 1000 / mspt);
        if (tps < 0 && mspt == 0) tps = 20;
        if (tps >= 0) tpsAtual = Math.min(20, tps);
    }

    /** Linha "Can't keep up!" do servidor: atraso de verdade, vale em qualquer versão. */
    private void verificarAtraso(String l) {
        Matcher m = P_ATRASO.matcher(l);
        if (!m.find()) return;
        long ms = Long.parseLong(m.group(1));
        if (ms < 2000) return;
        SwingUtilities.invokeLater(() -> avisarLag("o servidor ficou " + fmt(ms / 1000.0, 1)
                + " s atrasado (" + m.group(2) + " ticks)"));
    }

    /** Gráfico de linha simples da série escolhida (0 = TPS, 1 = RAM, 2 = CPU). */
    class Grafico extends JComponent {
        private static final long serialVersionUID = 1L;
        private final int serie;
        double max;
        private final Color cor;

        Grafico(int serie, double max, Color cor, String unidade) {
            this.serie = serie;
            this.max = max;
            this.cor = cor;
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            g.setColor(new Color(255, 255, 255, 10));
            g.fillRoundRect(0, 0, w - 1, h - 1, 10, 10);
            g.setColor(new Color(255, 255, 255, 22));
            for (int i = 1; i < 4; i++) g.drawLine(6, h * i / 4, w - 6, h * i / 4);
            List<double[]> c;
            synchronized (amostras) {
                c = new ArrayList<>(amostras);
            }
            double teto = max > 0 ? max : 1;
            if (serie == 1 && max <= 0) for (double[] a : c) teto = Math.max(teto, a[1] * 1.15);
            java.awt.geom.Path2D.Double linha = new java.awt.geom.Path2D.Double();
            boolean iniciou = false;
            double ultimoX = 0;
            double primeiroX = 0;
            for (int i = 0; i < c.size(); i++) {
                double v = c.get(i)[serie];
                if (v < 0) continue;
                double x = 6 + (w - 12) * (double) (AMOSTRAS - c.size() + i) / (AMOSTRAS - 1);
                double y = h - 6 - (h - 12) * Math.min(1, v / teto);
                if (!iniciou) {
                    linha.moveTo(x, y);
                    primeiroX = x;
                    iniciou = true;
                } else {
                    linha.lineTo(x, y);
                }
                ultimoX = x;
            }
            if (iniciou) {
                java.awt.geom.Path2D.Double area = new java.awt.geom.Path2D.Double(linha);
                area.lineTo(ultimoX, h - 6);
                area.lineTo(primeiroX, h - 6);
                area.closePath();
                g.setPaint(new GradientPaint(0, 0, new Color(cor.getRed(), cor.getGreen(), cor.getBlue(), 90),
                        0, h, new Color(cor.getRed(), cor.getGreen(), cor.getBlue(), 5)));
                g.fill(area);
                g.setColor(cor);
                g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(linha);
            } else {
                g.setColor(COR_SUAVE);
                g.setFont(getFont() != null ? getFont().deriveFont(11f) : fonteBase().deriveFont(11f));
                String t = "sem dados ainda";
                g.drawString(t, (w - g.getFontMetrics().stringWidth(t)) / 2, h / 2 + 4);
            }
            g.dispose();
        }
    }

    // ================================================================== Aba Mods (Modrinth)

    static class ModHit {
        String id, slug, titulo, autor, descricao, iconUrl, clienteLado, servidorLado;
        long downloads;
        boolean instalado;
    }

    static class ModInstalado {
        File arquivo;
        String titulo, versao, projetoId;
    }

    private final DefaultListModel<ModHit> modsBuscaModel = new DefaultListModel<>();
    private final JList<ModHit> modsBuscaList = new JList<>(modsBuscaModel);
    private final DefaultListModel<ModInstalado> modsInstModel = new DefaultListModel<>();
    private final JList<ModInstalado> modsInstList = new JList<>(modsInstModel);
    private final JTextField modsBuscaField = new JTextField();
    private final JLabel modsFiltroLbl = new JLabel(" ");
    private final JLabel modsInstTitulo = new JLabel(" ");
    private final JButton modsInstalarBtn = new JButton("Instalar");
    private final Map<String, ImageIcon> iconesMods = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ExecutorService baixaIcones = java.util.concurrent.Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "icones-mods");
        t.setDaemon(true);
        return t;
    });
    private final Set<String> projetosInstalados = Collections.synchronizedSet(new HashSet<>());
    private final Map<String, String[]> cacheHashMods = new java.util.concurrent.ConcurrentHashMap<>(); // nome|tam|data -> {sha1}
    private volatile int buscaSeq;
    private volatile boolean instalandoMod;

    private JComponent montarAbaMods() {
        modsBuscaField.putClientProperty("JTextField.placeholderText", "Nome do mod (ex.: JEI, Waystones, Create)");
        JButton buscar = new JButton("Buscar");
        buscar.addActionListener(e -> buscarMods());
        modsBuscaField.addActionListener(e -> buscarMods());
        JPanel linhaBusca = new JPanel(new BorderLayout(6, 0));
        linhaBusca.setOpaque(false);
        linhaBusca.add(modsBuscaField, BorderLayout.CENTER);
        linhaBusca.add(buscar, BorderLayout.EAST);
        modsFiltroLbl.setForeground(COR_SUAVE);

        modsBuscaList.setFixedCellHeight(62);
        modsBuscaList.setFixedCellWidth(300);
        modsBuscaList.setVisibleRowCount(5);
        modsBuscaList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        modsBuscaList.setCellRenderer(new RenderMod());
        modsBuscaList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) instalarModEscolhido();
            }
        });
        JScrollPane sb = new JScrollPane(modsBuscaList);
        sb.setPreferredSize(new Dimension(400, 300));

        modsInstalarBtn.addActionListener(e -> instalarModEscolhido());
        JButton site = new JButton("Ver no site");
        site.addActionListener(e -> {
            ModHit h = modsBuscaList.getSelectedValue();
            if (h == null) return;
            try {
                Desktop.getDesktop().browse(URI.create("https://modrinth.com/mod/" + h.slug));
            } catch (Exception ex) {
                log("Não consegui abrir o navegador: " + ex.getMessage());
            }
        });
        JPanel bb = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bb.setOpaque(false);
        bb.add(modsInstalarBtn);
        bb.add(site);
        JLabel nota = new JLabel("<html><div style='width:430px'><font color='#8b96a5'>Instala a versão certa para o seu "
                + "Minecraft, junto com as dependências. Quem for jogar precisa ter os mesmos mods.</font></div></html>");
        bb.add(nota);

        JPanel topoBusca = new JPanel(new BorderLayout(0, 6));
        topoBusca.setOpaque(false);
        topoBusca.add(linhaBusca, BorderLayout.NORTH);
        topoBusca.add(modsFiltroLbl, BorderLayout.SOUTH);
        JPanel cartaoBusca = new JPanel(new BorderLayout(0, 8));
        cartaoBusca.setBorder(cartao("Procurar mods (Modrinth)"));
        cartaoBusca.add(topoBusca, BorderLayout.NORTH);
        cartaoBusca.add(sb, BorderLayout.CENTER);
        cartaoBusca.add(bb, BorderLayout.SOUTH);

        modsInstList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        modsInstList.setVisibleRowCount(6);
        modsInstList.setFixedCellWidth(300);
        modsInstList.setCellRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foco) {
                super.getListCellRendererComponent(l, v, i, sel, foco);
                if (v instanceof ModInstalado) {
                    ModInstalado m = (ModInstalado) v;
                    setText(m.titulo != null ? "<html><b>" + escaparHtml(m.titulo) + "</b>&nbsp;&nbsp;<font color='#8b96a5'>"
                            + escaparHtml(m.versao != null ? m.versao : "") + " · " + escaparHtml(m.arquivo.getName())
                            + "</font></html>" : m.arquivo.getName());
                }
                return this;
            }
        });
        JScrollPane si = new JScrollPane(modsInstList);
        si.setPreferredSize(new Dimension(400, 150));
        JButton remover = new JButton("Remover");
        remover.setToolTipText("Tira o mod da pasta (ele vai para a pasta mods-removidos, ao lado)");
        remover.addActionListener(e -> removerModsEscolhidos());
        JButton abrir = new JButton("Abrir pasta de mods");
        abrir.addActionListener(e -> {
            try {
                File d = new File(modsField.getText().trim());
                d.mkdirs();
                Desktop.getDesktop().open(d);
            } catch (Exception ex) {
                log("Não consegui abrir a pasta: " + ex.getMessage());
            }
        });
        JButton atualizar = new JButton("Atualizar lista");
        atualizar.addActionListener(e -> listarModsInstalados());
        JPanel bi = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bi.setOpaque(false);
        bi.add(remover);
        bi.add(abrir);
        bi.add(atualizar);
        JButton pacote = new JButton("Pacote pros amigos...");
        pacote.setToolTipText("Gera um .zip com estes mods, o instalador e o passo a passo para seus amigos");
        pacote.addActionListener(e -> abrirPacoteAmigos());
        bi.add(pacote);
        JButton importar = new JButton("Importar modpack...");
        importar.setToolTipText("Abre um modpack .mrpack (Modrinth) ou .zip (CurseForge / Server Pack) e prepara o servidor");
        importar.addActionListener(e -> importarModpack());
        bi.add(importar);
        JPanel cartaoInst = new JPanel(new BorderLayout(0, 8));
        cartaoInst.setBorder(cartao("Mods instalados"));
        modsInstTitulo.setForeground(COR_SUAVE);
        cartaoInst.add(modsInstTitulo, BorderLayout.NORTH);
        cartaoInst.add(si, BorderLayout.CENTER);
        cartaoInst.add(bi, BorderLayout.SOUTH);

        JPanel tudo = new JPanel(new BorderLayout(0, 8));
        tudo.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        tudo.add(cartaoBusca, BorderLayout.CENTER);
        tudo.add(cartaoInst, BorderLayout.SOUTH);
        return tudo;
    }

    /** "fabric", "forge", "neoforge" ou null (Vanilla). */
    private String loaderAtual() {
        int t = tipo();
        return t == 0 ? null : TIPOS[t];
    }

    private String versaoTela() {
        return String.valueOf(versaoBox.getEditor().getItem()).trim();
    }

    /** Ao abrir a aba: mostra o filtro e, se a busca estiver vazia, os mods mais baixados. */
    private void abrirAbaMods() {
        atualizarFiltroMods();
        if (modsBuscaModel.isEmpty() && loaderAtual() != null) buscarMods();
        listarModsInstalados();
    }

    private void atualizarFiltroMods() {
        String l = loaderAtual();
        if (l == null) {
            modsFiltroLbl.setText("Servidor Vanilla não usa mods. Escolha Forge, NeoForge ou Fabric na aba Servidor.");
            modsInstalarBtn.setEnabled(false);
        } else {
            String pasta = modsField.getText().trim();
            if (pasta.length() > 60) pasta = "..." + pasta.substring(pasta.length() - 57);
            modsFiltroLbl.setText("Mostrando mods para " + NOMES_CARREGADOR[tipo()] + " " + versaoTela()
                    + "   ·   instala em: " + pasta);
            modsInstalarBtn.setEnabled(!instalandoMod);
        }
    }

    @SuppressWarnings("unchecked")
    private void buscarMods() {
        atualizarFiltroMods();
        final String loader = loaderAtual();
        final String ver = versaoTela();
        if (loader == null || ver.isEmpty() || ver.equals("null")) {
            toast(loader == null ? "Escolha Forge, NeoForge ou Fabric na aba Servidor." : "Escolha a versão do Minecraft.",
                    AMARELO);
            return;
        }
        final String q = modsBuscaField.getText().trim();
        final int seq = ++buscaSeq;
        modsBuscaModel.clear();
        modsFiltroLbl.setText("Procurando" + (q.isEmpty() ? " os mods mais baixados" : " \"" + q + "\"") + "...");
        new Thread(() -> {
            try {
                String facets = "[[\"categories:" + loader + "\"],[\"versions:" + ver + "\"],[\"project_type:mod\"]]";
                String url = "https://api.modrinth.com/v2/search?limit=40&index=" + (q.isEmpty() ? "downloads" : "relevance")
                        + "&facets=" + URLEncoder.encode(facets, StandardCharsets.UTF_8)
                        + (q.isEmpty() ? "" : "&query=" + URLEncoder.encode(q, StandardCharsets.UTF_8));
                List<ModHit> hits = lerBuscaModrinth(lerJson(baixarTextoUa(url)));
                for (ModHit h : hits) h.instalado = projetosInstalados.contains(h.id);
                SwingUtilities.invokeLater(() -> {
                    if (seq != buscaSeq) return;
                    for (ModHit h : hits) modsBuscaModel.addElement(h);
                    atualizarFiltroMods();
                    if (hits.isEmpty()) modsFiltroLbl.setText("Nenhum mod encontrado para " + NOMES_CARREGADOR[tipo()]
                            + " " + ver + (q.isEmpty() ? "." : " com \"" + q + "\"."));
                });
                for (ModHit h : hits) carregarIconeMod(h);
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    if (seq == buscaSeq) modsFiltroLbl.setText("Não consegui buscar no Modrinth: " + e.getMessage());
                });
            }
        }, "busca-mods").start();
    }

    @SuppressWarnings("unchecked")
    static List<ModHit> lerBuscaModrinth(Object json) {
        List<ModHit> r = new ArrayList<>();
        Object hits = caminhoJson(json, "hits");
        if (!(hits instanceof List)) return r;
        for (Object o : (List<Object>) hits) {
            ModHit h = new ModHit();
            h.id = txt(caminhoJson(o, "project_id"));
            h.slug = txt(caminhoJson(o, "slug"));
            h.titulo = txt(caminhoJson(o, "title"));
            h.autor = txt(caminhoJson(o, "author"));
            h.descricao = txt(caminhoJson(o, "description"));
            h.iconUrl = txt(caminhoJson(o, "icon_url"));
            h.clienteLado = txt(caminhoJson(o, "client_side"));
            h.servidorLado = txt(caminhoJson(o, "server_side"));
            try {
                h.downloads = Long.parseLong(txt(caminhoJson(o, "downloads")));
            } catch (Exception ignored) {
            }
            if (h.id != null) r.add(h);
        }
        return r;
    }

    private static String txt(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    static String fmtDownloads(long n) {
        if (n >= 1_000_000) return fmt(n / 1_000_000.0, 1) + " mi";
        if (n >= 1_000) return Math.round(n / 1000.0) + " mil";
        return String.valueOf(n);
    }

    private void carregarIconeMod(ModHit h) {
        if (h.iconUrl == null || h.iconUrl.isEmpty() || iconesMods.containsKey(h.iconUrl)) return;
        baixaIcones.submit(() -> {
            try {
                HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(h.iconUrl)).header("User-Agent", UA)
                        .timeout(Duration.ofSeconds(15)).build(), HttpResponse.BodyHandlers.ofByteArray());
                java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new ByteArrayInputStream(r.body()));
                if (img == null) return;
                java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(40, 40, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = out.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setClip(new java.awt.geom.RoundRectangle2D.Float(0, 0, 40, 40, 10, 10));
                g.drawImage(img, 0, 0, 40, 40, null);
                g.dispose();
                iconesMods.put(h.iconUrl, new ImageIcon(out));
                SwingUtilities.invokeLater(modsBuscaList::repaint);
            } catch (Exception ignored) {
            }
        });
    }

    /** Célula da busca: ícone, nome, autor/downloads, descrição e etiquetas. */
    class RenderMod extends JPanel implements ListCellRenderer<ModHit> {
        private static final long serialVersionUID = 1L;
        private final JLabel icone = new JLabel();
        private final JLabel titulo = new JLabel();
        private final JLabel desc = new JLabel();
        private final JLabel etiqueta = new JLabel();

        RenderMod() {
            super(new BorderLayout(10, 0));
            setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 10));
            icone.setPreferredSize(new Dimension(40, 40));
            icone.setVerticalAlignment(SwingConstants.TOP);
            JPanel meio = new JPanel(new GridLayout(2, 1));
            meio.setOpaque(false);
            meio.add(titulo);
            meio.add(desc);
            desc.setForeground(COR_SUAVE);
            add(icone, BorderLayout.WEST);
            add(meio, BorderLayout.CENTER);
            add(etiqueta, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends ModHit> l, ModHit h, int i, boolean sel, boolean foco) {
            setOpaque(true);
            setBackground(sel ? l.getSelectionBackground() : l.getBackground());
            ImageIcon ic = h.iconUrl != null ? iconesMods.get(h.iconUrl) : null;
            icone.setIcon(ic != null ? ic : new CabecaIcone(h.titulo != null ? h.titulo : "?"));
            titulo.setText("<html><b>" + escaparHtml(h.titulo == null ? h.slug : h.titulo) + "</b>&nbsp;&nbsp;<font color='#8b96a5'>por "
                    + escaparHtml(h.autor == null ? "?" : h.autor) + " · " + fmtDownloads(h.downloads) + " downloads</font></html>");
            titulo.setForeground(sel ? l.getSelectionForeground() : l.getForeground());
            String d = h.descricao == null ? "" : h.descricao;
            desc.setText(d.length() > 110 ? d.substring(0, 107) + "..." : d);
            desc.setToolTipText(d);
            if (h.instalado) {
                etiqueta.setText("<html><font color='#22c55e'><b>Instalado</b></font></html>");
            } else if ("unsupported".equals(h.servidorLado)) {
                etiqueta.setText("<html><font color='#f59e0b'>Só no jogo<br>(não vai pro servidor)</font></html>");
            } else if ("unsupported".equals(h.clienteLado)) {
                etiqueta.setText("<html><font color='#60a5fa'>Só no servidor</font></html>");
            } else {
                etiqueta.setText("");
            }
            return this;
        }
    }

    private void instalarModEscolhido() {
        ModHit h = modsBuscaList.getSelectedValue();
        if (h == null) {
            toast("Escolha um mod na lista.", AMARELO);
            return;
        }
        String loader = loaderAtual();
        String ver = versaoTela();
        File pasta = new File(modsField.getText().trim());
        if (loader == null) return;
        if (modsField.getText().isBlank()) {
            toast("Escolha a pasta de mods na aba Servidor.", AMARELO);
            return;
        }
        if (instalandoMod) return;
        instalandoMod = true;
        modsInstalarBtn.setEnabled(false);
        modsInstalarBtn.setText("Instalando...");
        new Thread(() -> {
            List<String> feitos = new ArrayList<>();
            String erro = null;
            try {
                pasta.mkdirs();
                identificarModsInstalados(pasta);
                instalarProjeto(h.id, h.titulo, loader, ver, pasta, feitos, 0);
            } catch (Exception e) {
                erro = e.getMessage();
            }
            final String err = erro;
            SwingUtilities.invokeLater(() -> {
                instalandoMod = false;
                modsInstalarBtn.setText("Instalar");
                atualizarFiltroMods();
                if (err != null) {
                    log("Não consegui instalar " + h.titulo + ": " + err);
                    JOptionPane.showMessageDialog(this, "Não consegui instalar " + h.titulo + ":\n" + err,
                            "Instalar mod", JOptionPane.WARNING_MESSAGE);
                } else if (feitos.isEmpty()) {
                    toast(h.titulo + " já estava instalado.", AZUL);
                } else {
                    log("Mods instalados em " + pasta + ": " + String.join(", ", feitos));
                    toast("Instalado: " + String.join(", ", feitos) + ". Reinicie o jogo e o servidor para usar.", VERDE);
                }
                h.instalado = err == null;
                modsBuscaList.repaint();
                listarModsInstalados();
            });
        }, "instalar-mod").start();
    }

    /** Baixa a versão certa do projeto e as dependências obrigatórias (até 3 níveis). */
    @SuppressWarnings("unchecked")
    private void instalarProjeto(String projetoId, String nome, String loader, String ver, File pasta,
                                 List<String> feitos, int nivel) throws Exception {
        if (projetosInstalados.contains(projetoId) || nivel > 3) return;
        Object vs = lerJson(baixarTextoUa(urlModrinth(projetoId, loader, ver)));
        if (!(vs instanceof List) || ((List<Object>) vs).isEmpty()) {
            throw new IOException((nome != null ? nome : "Esse mod") + " não tem versão para " + NOMES_CARREGADOR[tipo()]
                    + " " + ver + ".");
        }
        Object versao = escolherVersaoModrinth((List<Object>) vs);
        String[] arq = arquivoModrinth(List.of(versao));
        if (arq == null) throw new IOException("Resposta inesperada do Modrinth.");
        if (nome == null) nome = txt(caminhoJson(versao, "name"));
        File destino = new File(pasta, arq[1]);
        if (!destino.isFile()) {
            log("Baixando " + arq[1] + "...");
            baixarArquivo(arq[0], destino);
            if (arq[2] != null && !sha1(destino).equalsIgnoreCase(arq[2])) {
                destino.delete();
                throw new IOException("O arquivo de " + nome + " veio corrompido. Tente de novo.");
            }
            feitos.add(nome != null ? nome : arq[1]);
        }
        projetosInstalados.add(projetoId);
        Object deps = caminhoJson(versao, "dependencies");
        if (deps instanceof List) {
            for (Object d : (List<Object>) deps) {
                if (!"required".equals(txt(caminhoJson(d, "dependency_type")))) continue;
                String pid = txt(caminhoJson(d, "project_id"));
                if (pid == null || projetosInstalados.contains(pid)) continue;
                String titulo = null;
                try {
                    titulo = txt(caminhoJson(lerJson(baixarTextoUa("https://api.modrinth.com/v2/project/" + pid)), "title"));
                } catch (Exception ignored) {
                }
                log("Dependência necessária: " + (titulo != null ? titulo : pid));
                instalarProjeto(pid, titulo, loader, ver, pasta, feitos, nivel + 1);
            }
        }
    }

    /** Versão mais nova que seja "release"; se não houver, a mais nova de todas. */
    @SuppressWarnings("unchecked")
    static Object escolherVersaoModrinth(List<Object> vs) {
        for (Object v : vs) if ("release".equals(caminhoJson(v, "version_type"))) return v;
        return vs.get(0);
    }

    /** Descobre (pelo SHA-1 dos arquivos) quais mods da pasta vieram do Modrinth e de qual projeto. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> identificarModsInstalados(File pasta) {
        Map<String, Object> porHash = new HashMap<>();
        File[] jars = pasta.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
        if (jars == null || jars.length == 0) return porHash;
        List<String> hashes = new ArrayList<>();
        Map<String, File> arqPorHash = new HashMap<>();
        for (File j : jars) {
            String chave = j.getName() + "|" + j.length() + "|" + j.lastModified();
            String[] c = cacheHashMods.get(chave);
            try {
                if (c == null) {
                    c = new String[]{sha1(j)};
                    cacheHashMods.put(chave, c);
                }
                hashes.add(c[0]);
                arqPorHash.put(c[0], j);
            } catch (Exception ignored) {
            }
        }
        try {
            StringBuilder body = new StringBuilder("{\"algorithm\":\"sha1\",\"hashes\":[");
            for (int i = 0; i < hashes.size(); i++) body.append(i > 0 ? "," : "").append('"').append(hashes.get(i)).append('"');
            body.append("]}");
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("https://api.modrinth.com/v2/version_files"))
                    .header("User-Agent", UA).header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(40))
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() / 100 == 2) {
                Object o = lerJson(r.body());
                if (o instanceof Map) {
                    for (Map.Entry<String, Object> e : ((Map<String, Object>) o).entrySet()) {
                        porHash.put(e.getKey(), e.getValue());
                        String pid = txt(caminhoJson(e.getValue(), "project_id"));
                        if (pid != null) projetosInstalados.add(pid);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        porHash.put("__arquivos__", arqPorHash);
        return porHash;
    }

    @SuppressWarnings("unchecked")
    private void listarModsInstalados() {
        final File pasta = new File(modsField.getText().trim());
        modsInstTitulo.setText("Lendo a pasta de mods...");
        new Thread(() -> {
            File[] jars = pasta.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
            List<ModInstalado> lista = new ArrayList<>();
            if (jars != null) {
                Arrays.sort(jars, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                for (File j : jars) {
                    ModInstalado m = new ModInstalado();
                    m.arquivo = j;
                    lista.add(m);
                }
                SwingUtilities.invokeLater(() -> mostrarInstalados(lista, pasta, false));
                Map<String, Object> info = identificarModsInstalados(pasta);
                Map<String, File> arqs = (Map<String, File>) info.remove("__arquivos__");
                Map<String, String> titulos = new HashMap<>();
                Set<String> ids = new LinkedHashSet<>();
                for (Object v : info.values()) {
                    String pid = txt(caminhoJson(v, "project_id"));
                    if (pid != null) ids.add(pid);
                }
                if (!ids.isEmpty()) {
                    try {
                        StringBuilder sb = new StringBuilder("[");
                        for (String id : ids) sb.append(sb.length() > 1 ? "," : "").append('"').append(id).append('"');
                        sb.append("]");
                        Object ps = lerJson(baixarTextoUa("https://api.modrinth.com/v2/projects?ids="
                                + URLEncoder.encode(sb.toString(), StandardCharsets.UTF_8)));
                        if (ps instanceof List) {
                            for (Object p : (List<Object>) ps) titulos.put(txt(caminhoJson(p, "id")), txt(caminhoJson(p, "title")));
                        }
                    } catch (Exception ignored) {
                    }
                }
                if (arqs != null) {
                    for (Map.Entry<String, Object> e : info.entrySet()) {
                        File f = arqs.get(e.getKey());
                        if (f == null) continue;
                        for (ModInstalado m : lista) {
                            if (m.arquivo.equals(f)) {
                                m.projetoId = txt(caminhoJson(e.getValue(), "project_id"));
                                m.versao = txt(caminhoJson(e.getValue(), "version_number"));
                                m.titulo = titulos.get(m.projetoId);
                            }
                        }
                    }
                }
            }
            SwingUtilities.invokeLater(() -> mostrarInstalados(lista, pasta, true));
        }, "listar-mods").start();
    }

    private void mostrarInstalados(List<ModInstalado> lista, File pasta, boolean fim) {
        modsInstModel.clear();
        for (ModInstalado m : lista) modsInstModel.addElement(m);
        modsInstTitulo.setText(!pasta.isDirectory() ? "A pasta de mods ainda não existe: " + pasta
                : lista.size() + " mod(s) em " + pasta + (fim ? "" : "   (identificando...)"));
        if (fim) {
            for (int i = 0; i < modsBuscaModel.size(); i++) {
                ModHit h = modsBuscaModel.get(i);
                h.instalado = projetosInstalados.contains(h.id);
            }
            modsBuscaList.repaint();
        }
    }

    private void removerModsEscolhidos() {
        List<ModInstalado> sel = modsInstList.getSelectedValuesList();
        if (sel.isEmpty()) {
            toast("Escolha um ou mais mods na lista.", AMARELO);
            return;
        }
        int r = JOptionPane.showConfirmDialog(this, "Tirar " + sel.size() + " mod(s) da pasta?\n"
                        + "Eles vão para a pasta \"mods-removidos\" (dá para pôr de volta depois).", "Remover mods",
                JOptionPane.OK_CANCEL_OPTION);
        if (r != JOptionPane.OK_OPTION) return;
        for (ModInstalado m : sel) {
            try {
                File dest = new File(m.arquivo.getParentFile().getParentFile(), "mods-removidos");
                dest.mkdirs();
                Files.move(m.arquivo.toPath(), new File(dest, m.arquivo.getName()).toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
                if (m.projetoId != null) projetosInstalados.remove(m.projetoId);
                log("Mod removido: " + m.arquivo.getName());
            } catch (Exception e) {
                log("Não consegui remover " + m.arquivo.getName() + ": " + e.getMessage());
            }
        }
        toast(sel.size() + " mod(s) removido(s). Reinicie o jogo e o servidor.", VERDE);
        listarModsInstalados();
    }

    // ================================================================== Atualização automática

    /** Repositório público do GitHub com as versões (dono/nome). Vazio = ainda não configurado. */
    static final String REPO_PADRAO = "Werneckin/mine-server";
    private volatile boolean procurandoAtualizacao;

    static String repoAtualizacao() {
        String r = PREFS.get("atualizacao.repo", "").trim();
        return r.isEmpty() ? REPO_PADRAO : r;
    }

    static class Lancamento {
        String versao, notas, urlJar, sha256, pagina;
        long tamanho;
    }

    /** Lê a resposta de /releases/latest do GitHub. */
    @SuppressWarnings("unchecked")
    static Lancamento lerLancamento(Object json) {
        String tag = txt(caminhoJson(json, "tag_name"));
        if (tag == null) return null;
        Lancamento l = new Lancamento();
        l.versao = tag.replaceFirst("^[vV]", "").trim();
        l.notas = txt(caminhoJson(json, "body"));
        l.pagina = txt(caminhoJson(json, "html_url"));
        Object assets = caminhoJson(json, "assets");
        if (assets instanceof List) {
            for (Object a : (List<Object>) assets) {
                String nome = txt(caminhoJson(a, "name"));
                if (nome == null || !nome.equalsIgnoreCase("MineServer.jar")) continue;
                l.urlJar = txt(caminhoJson(a, "browser_download_url"));
                String dig = txt(caminhoJson(a, "digest"));
                if (dig != null && dig.startsWith("sha256:")) l.sha256 = dig.substring(7);
                try {
                    l.tamanho = Long.parseLong(txt(caminhoJson(a, "size")));
                } catch (Exception ignored) {
                }
            }
        }
        if (l.sha256 == null && l.notas != null) {
            Matcher m = Pattern.compile("(?i)sha-?256[^0-9a-f]{0,20}([0-9a-f]{64})").matcher(l.notas);
            if (m.find()) l.sha256 = m.group(1);
        }
        return l;
    }

    /** Descobre a última versão sem a API do GitHub: segue o link /releases/latest e lê as notas do repositório. */
    static Lancamento lancamentoSemApi(String repo) throws Exception {
        HttpClient semRedirecionar = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(15)).build();
        String base = System.getProperty("mineserver.site.github", "https://github.com") + "/" + repo;
        HttpResponse<Void> r = semRedirecionar.send(HttpRequest.newBuilder(URI.create(base + "/releases/latest"))
                .header("User-Agent", UA).timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.discarding());
        String destino = r.headers().firstValue("Location").orElse("");
        Matcher m = Pattern.compile("/releases/tag/([^/?#]+)").matcher(destino);
        if (r.statusCode() / 100 != 3 || !m.find()) throw new IOException("HTTP " + r.statusCode());
        String tag = java.net.URLDecoder.decode(m.group(1), StandardCharsets.UTF_8);
        Lancamento l = new Lancamento();
        l.versao = tag.replaceFirst("^[vV]", "").trim();
        l.pagina = base + "/releases/tag/" + m.group(1);
        l.urlJar = base + "/releases/download/" + m.group(1) + "/MineServer.jar";
        try {
            HttpResponse<String> n = semRedirecionar.send(HttpRequest.newBuilder(URI.create(
                            System.getProperty("mineserver.raw.github", "https://raw.githubusercontent.com")
                                    + "/" + repo + "/" + m.group(1) + "/notas/" + m.group(1) + ".md"))
                    .header("User-Agent", UA).timeout(Duration.ofSeconds(20)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (n.statusCode() == 200) l.notas = n.body();
        } catch (Exception ignored) {
        }
        return l;
    }

    /** Confere se há versão nova. manual=true: avisa também quando já está atualizado ou deu erro. */
    private void procurarAtualizacao(boolean manual) {
        String repo = repoAtualizacao();
        if (repo.isEmpty()) {
            if (manual) JOptionPane.showMessageDialog(this, "A atualização automática ainda não foi configurada nesta "
                    + "versão.\nQuando sair a próxima, baixe o zip novo uma última vez.", "Atualizações",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (procurandoAtualizacao) return;
        procurandoAtualizacao = true;
        new Thread(() -> {
            try {
                HttpResponse<String> r = http.send(HttpRequest.newBuilder(
                                URI.create(System.getProperty("mineserver.api.github", "https://api.github.com")
                                        + "/repos/" + repo + "/releases/latest"))
                        .header("User-Agent", UA).header("Accept", "application/vnd.github+json")
                        .timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofString());
                Lancamento l;
                if (r.statusCode() == 403 || r.statusCode() == 429) {
                    // Limite de consultas do GitHub (60 por hora por IP; com IP compartilhado acaba rápido).
                    // Lê a versão pela página normal, que não tem esse limite.
                    l = lancamentoSemApi(repo);
                } else {
                    if (r.statusCode() == 404) throw new IOException("nenhuma versão publicada ainda");
                    if (r.statusCode() / 100 != 2) throw new IOException("HTTP " + r.statusCode());
                    l = lerLancamento(lerJson(r.body()));
                }
                if (l == null) throw new IOException("resposta inesperada");
                boolean nova = compararVersoes(l.versao, VERSAO_APP) > 0;
                SwingUtilities.invokeLater(() -> {
                    if (!nova) {
                        if (manual) toast("Você já está na versão mais nova (" + VERSAO_APP + ").", VERDE);
                    } else if (manual) {
                        oferecerAtualizacao(l);
                    } else if (!l.versao.equals(PREFS.get("atualizacao.pular", ""))) {
                        oferecerQuandoLivre(l);
                    }
                });
            } catch (Exception e) {
                if (manual) SwingUtilities.invokeLater(() -> toast("Não consegui procurar atualização: "
                        + e.getMessage(), AMARELO));
            } finally {
                procurandoAtualizacao = false;
            }
        }, "atualizacao").start();
    }

    /** Espera fechar janelas abertas (ex.: escolher o Minecraft) antes de mostrar o aviso. */
    private void oferecerQuandoLivre(Lancamento l) {
        for (Window w : Window.getWindows()) {
            if (w instanceof JDialog && w.isShowing()) {
                javax.swing.Timer t = new javax.swing.Timer(3000, e -> oferecerQuandoLivre(l));
                t.setRepeats(false);
                t.start();
                return;
            }
        }
        oferecerAtualizacao(l);
    }

    private void oferecerAtualizacao(Lancamento l) {
        JTextArea notas = new JTextArea(l.notas == null || l.notas.isBlank() ? "(sem descrição)" : l.notas.trim(), 10, 46);
        notas.setEditable(false);
        notas.setLineWrap(true);
        notas.setWrapStyleWord(true);
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.add(new JLabel("<html><b>Saiu a Fogueira " + escaparHtml(l.versao) + "</b> (você tem a " + VERSAO_APP
                + ").<br>O que mudou:</html>"), BorderLayout.NORTH);
        p.add(new JScrollPane(notas), BorderLayout.CENTER);
        String[] ops = {"Atualizar agora", "Depois", "Pular esta versão"};
        int r = JOptionPane.showOptionDialog(this, p, "Atualização disponível", JOptionPane.DEFAULT_OPTION,
                JOptionPane.INFORMATION_MESSAGE, null, ops, ops[0]);
        if (r == 2) {
            PREFS.put("atualizacao.pular", l.versao);
            toast("Ok, não vou avisar da " + l.versao + " de novo.", AZUL);
        } else if (r == 0) {
            instalarAtualizacao(l);
        }
    }

    /** Pasta e arquivo do MineServer.jar que está rodando (null se não estiver rodando de um .jar). */
    static File jarAtual() {
        try {
            File f = new File(MineServer.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return f.isFile() && f.getName().toLowerCase(Locale.ROOT).endsWith(".jar") ? f : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void instalarAtualizacao(Lancamento l) {
        File jar = jarAtual();
        if (jar == null || l.urlJar == null) {
            abrirPagina(l.pagina);
            return;
        }
        if (servidor != null) {
            JOptionPane.showMessageDialog(this, "Pare o servidor antes de atualizar a Fogueira.\n"
                    + "(Assim o mundo fica salvo direitinho.)", "Atualizar", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!jar.getParentFile().canWrite()) {
            JOptionPane.showMessageDialog(this, "Não tenho permissão para trocar o arquivo em\n" + jar.getParent()
                    + "\n\nBaixe a versão nova pela página que vai abrir.", "Atualizar", JOptionPane.WARNING_MESSAGE);
            abrirPagina(l.pagina);
            return;
        }
        toast("Baixando a Fogueira " + l.versao + "...", AZUL);
        log("Baixando a Fogueira " + l.versao + "...");
        new Thread(() -> {
            File novo = new File(jar.getParentFile(), "MineServer.jar.novo");
            try {
                baixarArquivo(l.urlJar, novo);
                if (l.tamanho > 0 && novo.length() != l.tamanho) throw new IOException("o download veio incompleto");
                if (l.sha256 != null && !sha256(novo).equalsIgnoreCase(l.sha256)) throw new IOException("o arquivo veio corrompido");
                try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(novo)) {
                    if (z.getEntry("MineServer.class") == null) throw new IOException("o arquivo baixado não é a Fogueira");
                }
                File script = escreverScriptTroca(jar, novo);
                log("Atualização baixada. Reiniciando a Fogueira...");
                SwingUtilities.invokeLater(() -> {
                    try {
                        salvarConfig();
                        if (ehWindows()) {
                            new ProcessBuilder("cmd", "/c", "start", "\"\"", "/min", script.getAbsolutePath())
                                    .directory(jar.getParentFile()).start();
                        } else {
                            new ProcessBuilder("sh", script.getAbsolutePath()).directory(jar.getParentFile())
                                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                        }
                        System.exit(0);
                    } catch (Exception e) {
                        JOptionPane.showMessageDialog(this, "Não consegui reiniciar sozinho: " + e.getMessage()
                                + "\nFeche a Fogueira e abra de novo.", "Atualizar", JOptionPane.WARNING_MESSAGE);
                    }
                });
            } catch (Exception e) {
                novo.delete();
                SwingUtilities.invokeLater(() -> {
                    log("Falha ao atualizar: " + e.getMessage());
                    JOptionPane.showMessageDialog(this, "Não consegui atualizar: " + e.getMessage()
                            + "\nTente de novo mais tarde.", "Atualizar", JOptionPane.WARNING_MESSAGE);
                });
            }
        }, "baixar-atualizacao").start();
    }

    /** Caminho do javaw/java que está rodando o app agora (para reabrir igual). */
    static String javaParaReabrir() {
        String cmd = ProcessHandle.current().info().command().orElse("java");
        File f = new File(cmd);
        if (ehWindows()) {
            File w = new File(f.getParentFile(), "javaw.exe");
            if (w.isFile()) return w.getAbsolutePath();
        }
        return f.isFile() ? f.getAbsolutePath() : (ehWindows() ? "javaw" : "java");
    }

    /** Script que espera o app fechar, troca o .jar e abre a versão nova. */
    static File escreverScriptTroca(File jar, File novo) throws IOException {
        String java = javaParaReabrir();
        File dir = jar.getParentFile();
        // Fogueira instalada (instalador): reabre pelo Fogueira.exe, que já usa o Java embutido.
        String exe = System.getProperty("jpackage.app-path");
        String reabrir = exe != null && new File(exe).isFile() ? "\"" + exe + "\""
                : "\"" + java + "\" -jar \"" + jar.getName() + "\"";
        if (ehWindows()) {
            File bat = new File(dir, "atualizar-mineserver.bat");
            String s = "@echo off\r\nchcp 65001 >nul\r\ncd /d \"" + dir.getAbsolutePath() + "\"\r\n"
                    + "set n=0\r\n:tenta\r\nping -n 3 127.0.0.1 >nul\r\n"
                    + "move /y \"" + novo.getName() + "\" \"" + jar.getName() + "\" >nul 2>&1\r\n"
                    + "if not errorlevel 1 goto abre\r\nset /a n+=1\r\nif %n% lss 20 goto tenta\r\n"
                    + "echo Nao consegui trocar o MineServer.jar. Feche a Fogueira e tente de novo.\r\npause\r\nexit /b\r\n"
                    + ":abre\r\nstart \"\" " + reabrir + "\r\n"
                    + "(goto) 2>nul & del \"%~f0\"\r\n";
            Files.write(bat.toPath(), s.getBytes(StandardCharsets.UTF_8));
            return bat;
        }
        File sh = new File(dir, "atualizar-mineserver.sh");
        String s = "#!/bin/sh\ncd \"" + dir.getAbsolutePath() + "\"\nsleep 2\n"
                + "mv -f \"" + novo.getName() + "\" \"" + jar.getName() + "\"\n"
                + "nohup \"" + java + "\" -jar \"" + jar.getName() + "\" >/dev/null 2>&1 &\nrm -f \"$0\"\n";
        Files.write(sh.toPath(), s.getBytes(StandardCharsets.UTF_8));
        sh.setExecutable(true);
        return sh;
    }

    private void abrirPagina(String url) {
        if (url == null) return;
        try {
            Desktop.getDesktop().browse(URI.create(url));
        } catch (Exception e) {
            log("Abra no navegador: " + url);
        }
    }

    // ================================================================== Túnel playit.gg (acesso de fora sem abrir porta)

    private static final String PLAYIT_API = System.getProperty("mineserver.api.playit", "https://api.playit.gg");
    private static final File PASTA_PLAYIT = new File(System.getProperty("user.home"), ".servidor-minecraft/playit");
    private final JCheckBox tunelChk = new JCheckBox("Túnel playit.gg: amigos entram de qualquer lugar, sem abrir porta e sem VPN");
    private final JTextField tunelField = campo();
    private volatile Process tunelProc;
    private volatile boolean tunelLigando;

    /** Chama a API do playit.gg. Devolve o "data" de uma resposta de sucesso. */
    private Object apiPlayit(String caminho, String corpo, String segredo) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(PLAYIT_API + caminho))
                .header("User-Agent", UA).header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(30)).POST(HttpRequest.BodyPublishers.ofString(corpo));
        if (segredo != null) b.header("Authorization", "Agent-Key " + segredo.trim());
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() == 429) throw new IOException("o playit.gg pediu para esperar um pouco (muitas tentativas)");
        Object o;
        try {
            o = lerJson(r.body());
        } catch (Exception e) {
            throw new IOException("resposta estranha do playit.gg (HTTP " + r.statusCode() + ")");
        }
        String status = txt(caminhoJson(o, "status"));
        if ("success".equals(status)) return caminhoJson(o, "data");
        Object d = caminhoJson(o, "data");
        String det = d instanceof Map ? txt(caminhoJson(d, "type")) + ": " + txt(caminhoJson(d, "message")) : txt(d);
        throw new ErroPlayit(det == null ? "HTTP " + r.statusCode() : det, "error".equals(status));
    }

    static class ErroPlayit extends IOException {
        private static final long serialVersionUID = 1L;
        final boolean deAutenticacao;

        ErroPlayit(String m, boolean erro) {
            super(m);
            deAutenticacao = erro && m != null && m.startsWith("auth");
        }
    }

    /** Arquivo de segredo do playit no Windows (o mesmo que o playit.exe usa). */
    static File tomlPlayit() {
        String base = ehWindows() ? System.getenv("LOCALAPPDATA") : null;
        if (base == null || base.isBlank()) return new File(PASTA_PLAYIT, "playit.toml");
        return new File(base, "playit_gg/playit.toml");
    }

    static String lerSegredoToml(File f) {
        try {
            if (!f.isFile()) return null;
            Matcher m = Pattern.compile("secret_key\\s*=\\s*\"([0-9a-fA-F]{16,})\"")
                    .matcher(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            return m.find() ? m.group(1) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Segredo do agente: o guardado pelo app, o de um playit já instalado ou um novo (o usuário aprova no navegador). */
    private String segredoPlayit() throws Exception {
        File meu = new File(PASTA_PLAYIT, "segredo.txt");
        List<String> candidatos = new ArrayList<>();
        if (meu.isFile()) candidatos.add(new String(Files.readAllBytes(meu.toPath()), StandardCharsets.UTF_8).trim());
        String doToml = lerSegredoToml(tomlPlayit());
        if (doToml != null) candidatos.add(doToml);
        for (String s : candidatos) {
            if (s.isEmpty()) continue;
            try {
                apiPlayit("/agents/rundata", "{}", s);
                guardarSegredoPlayit(s);
                return s;
            } catch (ErroPlayit e) {
                if (!e.deAutenticacao) throw e;
                log("Túnel: a chave salva do playit.gg não vale mais; vamos ligar de novo.");
            }
        }
        String s = aprovarNoNavegador();
        guardarSegredoPlayit(s);
        return s;
    }

    private void guardarSegredoPlayit(String s) throws IOException {
        PASTA_PLAYIT.mkdirs();
        Files.write(new File(PASTA_PLAYIT, "segredo.txt").toPath(), s.getBytes(StandardCharsets.UTF_8));
        File toml = tomlPlayit();
        if (!s.equals(lerSegredoToml(toml))) {
            toml.getParentFile().mkdirs();
            Files.write(toml.toPath(), ("secret_key = \"" + s + "\"\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Liga a Fogueira à conta do playit.gg: abre o navegador e espera a aprovação. */
    private String aprovarNoNavegador() throws Exception {
        byte[] b = new byte[5];
        new java.security.SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        String codigo = sb.toString();
        String url = "https://playit.gg/claim/" + codigo;
        final JDialog[] dlg = new JDialog[1];
        final boolean[] cancelado = {false};
        SwingUtilities.invokeAndWait(() -> {
            JDialog d = new JDialog(this, "Ligar o túnel (playit.gg)", false);
            JPanel p = new JPanel(new BorderLayout(0, 12));
            p.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));
            p.add(new JLabel("<html><div style='width:380px'><b>Só na primeira vez:</b> abri o site do playit.gg no "
                    + "navegador.<br><br>1. Crie uma conta grátis (ou entre com a sua).<br>2. Clique em "
                    + "<b>Approve</b> / <b>Aprovar</b> para ligar a Fogueira.<br><br>Esta janela fecha sozinha quando "
                    + "terminar.</div></html>"), BorderLayout.CENTER);
            JButton abrir = new JButton("Abrir o site de novo");
            abrir.addActionListener(e -> abrirPagina(url));
            JButton cancelar = new JButton("Cancelar");
            cancelar.addActionListener(e -> {
                cancelado[0] = true;
                d.dispose();
            });
            JPanel bs = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            bs.add(abrir);
            bs.add(cancelar);
            p.add(bs, BorderLayout.SOUTH);
            d.setContentPane(p);
            d.pack();
            d.setLocationRelativeTo(this);
            d.setVisible(true);
            dlg[0] = d;
        });
        boolean abriu = false;
        long fim = System.currentTimeMillis() + 15 * 60_000L;
        try {
            while (!cancelado[0] && System.currentTimeMillis() < fim) {
                String estado = txt(apiPlayit("/claim/setup", "{\"code\":\"" + codigo
                        + "\",\"agent_type\":\"self-managed\",\"version\":\"Fogueira " + VERSAO_APP + "\"}", null));
                if (!abriu) {
                    abrirPagina(url);
                    log("Túnel: aprove a Fogueira no site do playit.gg: " + url);
                    abriu = true;
                }
                if ("UserRejected".equals(estado)) throw new IOException("a ligação foi recusada no site do playit.gg");
                if ("UserAccepted".equals(estado)) break;
                Thread.sleep(2000);
            }
            if (cancelado[0]) throw new Cancelado();
            for (int i = 0; i < 30; i++) {
                try {
                    Object k = apiPlayit("/claim/exchange", "{\"code\":\"" + codigo + "\"}", null);
                    String s = txt(caminhoJson(k, "secret_key"));
                    if (s != null && !s.isBlank()) return s.trim();
                } catch (ErroPlayit e) {
                    if (e.deAutenticacao) throw e;
                }
                Thread.sleep(2000);
            }
            throw new IOException("o playit.gg não respondeu a tempo. Tente de novo.");
        } finally {
            SwingUtilities.invokeLater(() -> {
                if (dlg[0] != null) dlg[0].dispose();
            });
        }
    }

    /** Baixa (uma vez) o programa do playit.gg. */
    private File agentePlayit() throws Exception {
        String so = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arq = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        boolean arm = arq.contains("aarch64") || arq.contains("arm64");
        String[] nomes;
        File exe;
        if (so.contains("win")) {
            // A partir do playit 2.x o "playit.exe" é só a tela; quem leva as conexões é o playitd.
            nomes = new String[]{"playitd-windows-x86_64.exe"};
            exe = new File(PASTA_PLAYIT, "playitd.exe");
            new File(PASTA_PLAYIT, "playit.exe").delete();
        } else if (so.contains("linux")) {
            nomes = new String[]{arm ? "playit-linux-aarch64" : "playit-linux-amd64"};
            exe = new File(PASTA_PLAYIT, "playitd");
        } else {
            throw new IOException("o túnel embutido funciona só no Windows e no Linux. No Mac, instale o playit.gg pelo site.");
        }
        long semana = 7L * 24 * 3600 * 1000;
        if (exe.isFile() && exe.length() > 100_000 && System.currentTimeMillis() - exe.lastModified() < semana) return exe;
        PASTA_PLAYIT.mkdirs();
        Exception ultimo = null;
        for (String n : nomes) {
            try {
                log("Túnel: baixando o programa do playit.gg (" + n + ")...");
                File tmp = new File(PASTA_PLAYIT, n + ".baixando");
                baixarArquivo("https://github.com/playit-cloud/playit-agent/releases/latest/download/" + n, tmp);
                if (tmp.length() < 100_000) throw new IOException("arquivo pequeno demais");
                Files.move(tmp.toPath(), exe.toPath(), StandardCopyOption.REPLACE_EXISTING);
                exe.setExecutable(true);
                return exe;
            } catch (Exception e) {
                ultimo = e;
            }
        }
        if (exe.isFile() && exe.length() > 100_000) {
            log("Túnel: não consegui atualizar o playit (" + ultimo.getMessage() + "); usando o que já está baixado.");
            return exe;
        }
        throw new IOException("não consegui baixar o playit.gg: " + (ultimo == null ? "?" : ultimo.getMessage()));
    }

    /** Acha (ou cria) o túnel deste agente e devolve o endereço para os amigos. */
    @SuppressWarnings("unchecked")
    private String garantirTunel(String segredo, String agenteId, String tipo, String proto, int porta) throws Exception {
        Object achado = null;
        for (int tentativa = 0; tentativa < 40; tentativa++) {
            Object lista = apiPlayit("/tunnels/list", "{\"tunnel_id\":null,\"agent_id\":\"" + agenteId + "\"}", segredo);
            achado = null;
            Object ts = caminhoJson(lista, "tunnels");
            if (ts instanceof List) {
                for (Object t : (List<Object>) ts) {
                    if (!tipo.equals(txt(caminhoJson(t, "tunnel_type")))) continue;
                    String ag = txt(caminhoJson(t, "origin", "data", "agent_id"));
                    if (ag != null && !ag.equals(agenteId)) continue;
                    achado = t;
                    break;
                }
            }
            if (achado == null) {
                if (tentativa > 0) throw new IOException("o playit.gg não criou o túnel " + tipo);
                log("Túnel: criando o túnel " + (tipo.contains("bedrock") ? "Bedrock" : "Java") + " no playit.gg...");
                try {
                    apiPlayit("/tunnels/create", "{\"name\":\"Fogueira " + (tipo.contains("bedrock") ? "Bedrock" : "Java")
                            + "\",\"tunnel_type\":\"" + tipo + "\",\"port_type\":\"" + proto + "\",\"port_count\":1,"
                            + "\"origin\":{\"type\":\"agent\",\"data\":{\"agent_id\":\"" + agenteId
                            + "\",\"local_ip\":\"127.0.0.1\",\"local_port\":" + porta + "}},\"enabled\":true,"
                            + "\"alloc\":null,\"firewall_id\":null,\"proxy_protocol\":null}", segredo);
                } catch (ErroPlayit e) {
                    throw new IOException("o playit.gg não deixou criar o túnel (" + e.getMessage() + ").\n"
                            + "Crie no site playit.gg: Add Tunnel > " + (tipo.contains("bedrock") ? "Minecraft Bedrock" : "Minecraft Java")
                            + ", porta local " + porta + ". A Fogueira usa ele sozinho depois.");
                }
                continue;
            }
            String portaLocal = txt(caminhoJson(achado, "origin", "data", "local_port"));
            if (portaLocal != null && !portaLocal.equals(String.valueOf(porta))) {
                log("Túnel: ajustando a porta do túnel para " + porta + "...");
                apiPlayit("/tunnels/update", "{\"tunnel_id\":\"" + txt(caminhoJson(achado, "id"))
                        + "\",\"local_ip\":\"127.0.0.1\",\"local_port\":" + porta + ",\"agent_id\":\"" + agenteId
                        + "\",\"enabled\":true}", segredo);
                continue;
            }
            String st = txt(caminhoJson(achado, "alloc", "status"));
            if ("allocated".equals(st)) {
                Object a = caminhoJson(achado, "alloc", "data");
                String dominio = txt(caminhoJson(a, "assigned_domain"));
                String srv = txt(caminhoJson(a, "assigned_srv"));
                String p = txt(caminhoJson(a, "port_start"));
                if (tipo.equals("minecraft-java") && srv != null && !srv.isBlank()) return srv;
                return dominio + ":" + p;
            }
            if ("disabled".equals(st)) throw new IOException("o túnel está desativado no site do playit.gg ("
                    + txt(caminhoJson(achado, "alloc", "data", "reason")) + ")");
            final String estado = st;
            final int seg = tentativa * 3;
            SwingUtilities.invokeLater(() -> tunelField.setText("esperando o playit.gg liberar o endereço (" + estado + ", " + seg + "s)..."));
            if (tentativa % 10 == 9) {
                log("Túnel: o playit.gg ainda não liberou o endereço (estado: " + estado + "). Esperando...");
                anotarPlayit("tunnels/list: " + lista);
            }
            Thread.sleep(3000);
        }
        anotarPlayit("desisti; último túnel: " + achado);
        throw new IOException("o playit.gg não liberou o endereço em 2 minutos (estado: "
                + txt(caminhoJson(achado, "alloc", "status")) + "). Veja em playit.gg > Tunnels se o túnel aparece e se o seu e-mail está confirmado");
    }

    /** Guarda uma linha de diagnóstico do túnel em playit/fogueira-tunel.log. */
    static void anotarPlayit(String linha) {
        try {
            PASTA_PLAYIT.mkdirs();
            Files.write(new File(PASTA_PLAYIT, "fogueira-tunel.log").toPath(),
                    (new java.util.Date() + "  " + linha + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {
        }
    }

    /** Liga o túnel quando o servidor fica online. */
    private void iniciarTunel(int portaJava) {
        if (!tunelChk.isSelected() || tunelLigando || tunelProc != null) return;
        tunelLigando = true;
        SwingUtilities.invokeLater(() -> tunelField.setText("ligando o túnel..."));
        final boolean comBedrock = bedrockAtivo;
        final int portaBr = portaBedrock;
        new Thread(() -> {
            try {
                File exe = agentePlayit();
                SwingUtilities.invokeLater(() -> tunelField.setText("ligando o túnel: conferindo a conta do playit.gg..."));
                String segredo = segredoPlayit();
                Object run = apiPlayit("/agents/rundata", "{}", segredo);
                String agenteId = txt(caminhoJson(run, "agent_id"));
                String conta = txt(caminhoJson(run, "account_status"));
                if ("email-not-verified".equals(conta)) log("Túnel: confirme o seu e-mail no playit.gg (veja a caixa de entrada).");
                if (agenteId == null) throw new IOException("o playit.gg não informou o agente");
                // Liga o programa do playit (é ele que leva as conexões até o servidor).
                // Roda o próprio serviço do playit (playitd) com o segredo num arquivo nosso, sem
                // depender de serviço instalado no Windows nem de janela.
                File tomlNosso = new File(PASTA_PLAYIT, "playit.toml");
                Files.write(tomlNosso.toPath(), ("secret_key = \"" + segredo + "\"\n").getBytes(StandardCharsets.UTF_8));
                List<String> cmd = new ArrayList<>();
                cmd.add(exe.getAbsolutePath());
                cmd.add("--secret-path");
                cmd.add(tomlNosso.getAbsolutePath());
                cmd.add("--socket-path");
                cmd.add(ehWindows() ? "\\\\.\\pipe\\fogueira-playit-" + ProcessHandle.current().pid()
                        : new File(PASTA_PLAYIT, "playitd.sock").getAbsolutePath());
                if (servidor == null) return;
                ProcessBuilder pb = new ProcessBuilder(cmd).directory(PASTA_PLAYIT).redirectErrorStream(true);
                pb.environment().put("PLAYIT_LOG", "info");
                Process p = pb.start();
                p.getOutputStream().close();
                tunelProc = p;
                File logPlayit = new File(PASTA_PLAYIT, "playit.log");
                Thread leitor = new Thread(() -> {
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                         PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(logPlayit), StandardCharsets.UTF_8), true)) {
                        String l;
                        while ((l = r.readLine()) != null) {
                            String s = l.replaceAll("\u001B\\[[0-9;]*m", "");
                            w.println(s);
                            if (s.contains("ERROR") || s.contains("WARN") || s.contains("error:")) log("[playit] " + s.trim());
                        }
                    } catch (IOException ignored) {
                    }
                    if (tunelProc == p) {
                        int cod = p.isAlive() ? 0 : p.exitValue();
                        log("Túnel: o programa do playit.gg fechou sozinho (código " + cod + "). Detalhes em " + logPlayit);
                    }
                }, "playit-saida");
                leitor.setDaemon(true);
                leitor.start();
                Thread.sleep(1500);
                if (!p.isAlive()) throw new IOException("o programa do playit.gg não abriu (código " + p.exitValue()
                        + "). Detalhes em " + logPlayit);
                anotarPlayit("agente " + agenteId + " conta=" + conta);
                SwingUtilities.invokeLater(() -> tunelField.setText("ligando o túnel: criando o endereço..."));
                String java = garantirTunel(segredo, agenteId, "minecraft-java", "tcp", portaJava);
                String br = null;
                if (comBedrock) {
                    try {
                        br = garantirTunel(segredo, agenteId, "minecraft-bedrock", "udp", portaBr);
                    } catch (Exception e) {
                        log("Túnel Bedrock: " + e.getMessage());
                    }
                }
                final String texto = java + (br != null ? "    |    Bedrock: " + br : "");
                log("Túnel ligado! Amigos de qualquer lugar entram por: " + java
                        + (br != null ? "   (Bedrock: " + br.replace(":", "  porta ") + ")" : ""));
                SwingUtilities.invokeLater(() -> {
                    if (servidor == null) return;
                    tunelField.setText(texto);
                    PREFS.put("tunel.endereco", java);
                    toast("Túnel ligado: " + java, VERDE);
                });
            } catch (Cancelado e) {
                log("Túnel cancelado.");
                SwingUtilities.invokeLater(() -> tunelField.setText("cancelado"));
                pararTunel();
            } catch (Exception e) {
                log("Túnel: não consegui ligar (" + e.getMessage() + ").");
                SwingUtilities.invokeLater(() -> tunelField.setText("não ligou (veja o console)"));
                pararTunel();
            } finally {
                tunelLigando = false;
            }
        }, "tunel").start();
    }

    private void pararTunel() {
        Process p = tunelProc;
        tunelProc = null;
        if (p != null) {
            p.descendants().forEach(ProcessHandle::destroy);
            p.destroy();
        }
    }

    // ================================================================== Java automático

    static final File PASTA_JAVAS = new File(System.getProperty("user.home"), ".servidor-minecraft/java");

    /** Baixa o Java (Eclipse Temurin JRE) da versão pedida para ~/.servidor-minecraft/java/<versão>. */
    private File baixarJava(int v) {
        String so = ehWindows() ? "windows" : System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("mac") ? "mac" : "linux";
        String arch = System.getProperty("os.arch", "").matches("aarch64|arm64") ? "aarch64" : "x64";
        String url = "https://api.adoptium.net/v3/binary/latest/" + v + "/ga/" + so + "/" + arch + "/jre/hotspot/normal/eclipse";
        File destino = new File(PASTA_JAVAS, String.valueOf(v));
        File arq = new File(PASTA_JAVAS, "java" + v + (so.equals("windows") ? ".zip" : ".tar.gz"));
        try {
            log("Baixando o Java " + v + " (Eclipse Temurin, uns 45 MB). Só acontece uma vez...");
            definirStatus("Baixando o Java " + v + "...");
            baixarArquivo(url, arq);
            apagarPasta(destino);
            destino.mkdirs();
            if (arq.getName().endsWith(".zip")) {
                extrairZip(arq, destino);
            } else {
                Process p = new ProcessBuilder("tar", "xzf", arq.getAbsolutePath(), "-C", destino.getAbsolutePath())
                        .redirectErrorStream(true).start();
                p.getInputStream().readAllBytes();
                if (p.waitFor() != 0) throw new IOException("não consegui extrair o Java");
            }
            arq.delete();
            String nome = ehWindows() ? "java.exe" : "java";
            try (java.util.stream.Stream<Path> s = Files.walk(destino.toPath(), 5)) {
                Optional<Path> bin = s.filter(x -> x.getFileName().toString().equals(nome) && x.getParent() != null
                        && x.getParent().getFileName().toString().equals("bin")).findFirst();
                if (bin.isPresent()) {
                    bin.get().toFile().setExecutable(true);
                    log("Java " + v + " instalado em " + bin.get().getParent().getParent());
                    return bin.get().toFile();
                }
            }
            throw new IOException("o arquivo baixado não tem o java");
        } catch (Exception e) {
            arq.delete();
            log("Não consegui baixar o Java " + v + " sozinho: " + e.getMessage());
            return null;
        }
    }

    private static void extrairZip(File zip, File destino) throws IOException {
        Path raiz = destino.toPath().toAbsolutePath().normalize();
        try (ZipInputStream zi = new ZipInputStream(new FileInputStream(zip))) {
            ZipEntry e;
            while ((e = zi.getNextEntry()) != null) {
                Path alvo = raiz.resolve(e.getName()).normalize();
                if (!alvo.startsWith(raiz)) continue;
                if (e.isDirectory()) {
                    Files.createDirectories(alvo);
                } else {
                    Files.createDirectories(alvo.getParent());
                    Files.copy(zi, alvo, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    // ================================================================== Diagnóstico de crash

    /** Últimas linhas do console do servidor (para explicar um crash). */
    private final ArrayDeque<String> ultimasLinhas = new ArrayDeque<>();

    private void guardarLinha(String l) {
        synchronized (ultimasLinhas) {
            ultimasLinhas.addLast(l);
            while (ultimasLinhas.size() > 800) ultimasLinhas.removeFirst();
        }
    }

    /** Um problema reconhecido: título, explicação em português, ação sugerida e um parâmetro da ação. */
    record Problema(String titulo, String explicacao, String acao, String param) {
    }

    private static String achar(String texto, String regex) {
        Matcher m = Pattern.compile(regex).matcher(texto);
        return m.find() ? m.group(1) : null;
    }

    /** Lê o log (e o crash report, se houver) e explica o que derrubou o servidor. */
    static List<Problema> diagnosticarCrash(String t) {
        List<Problema> r = new ArrayList<>();
        String classe = achar(t, "class file version (\\d+)\\.0");
        if (t.contains("UnsupportedClassVersionError") || classe != null) {
            int java = classe != null ? Integer.parseInt(classe) - 44 : 0;
            r.add(new Problema("Java errado", "O servidor (ou um mod) precisa do Java " + (java > 0 ? java : "mais novo")
                    + ", mas foi aberto com um Java mais antigo. Deixe o campo \"Java do servidor\" vazio: o app escolhe "
                    + "(ou baixa) o Java certo sozinho.", "java", String.valueOf(java)));
        }
        if (t.contains("Could not reserve enough space") || t.contains("Invalid maximum heap size")
                || t.contains("Could not create the Java Virtual Machine") && t.contains("heap")) {
            r.add(new Problema("Memória demais pedida", "O Java não conseguiu reservar a memória pedida no campo Memória. "
                    + "Diminua o valor (o PC precisa ter essa memória livre).", "ram-menos", null));
        } else if (t.contains("OutOfMemoryError")) {
            r.add(new Problema("Faltou memória", "O servidor ficou sem memória (OutOfMemoryError). Modpacks grandes "
                    + "precisam de 6 a 8 GB. Aumente o campo Memória.", "ram-mais", null));
        }
        if (t.contains("FAILED TO BIND TO PORT") || t.contains("Address already in use")
                || t.contains("BindException")) {
            r.add(new Problema("Porta ocupada", "Outro programa (talvez outro servidor aberto) já está usando a porta. "
                    + "Feche o outro servidor ou use outra porta.", "porta", null));
        }
        if (t.contains("DuplicateModsFoundException") || t.contains("Found duplicate mods")
                || t.contains("Duplicate mods found") || t.contains("duplicate mod")) {
            String mod = achar(t, "(?i)duplicate mods?(?: found)?[^\\n]*?(?:Mod ID: ?)?'([^']+)'");
            r.add(new Problema("Mods repetidos", "Tem o mesmo mod duas vezes na pasta de mods"
                    + (mod != null ? " (" + mod + ")" : "") + ", provavelmente em versões diferentes. "
                    + "Deixe só a versão mais nova.", "pasta-mods", null));
        }
        // Forge/NeoForge: "Mod X requires Y 1.2 or above" ; Fabric: "Mod 'X' (x) ... requires ... of 'Y'"
        Set<String> faltando = new LinkedHashSet<>();
        Set<String> base = Set.of("minecraft", "forge", "neoforge", "fabricloader", "fabric-loader", "java", "version", "any");
        for (String rx : new String[]{
                "Mod '?([\\w.-]+)'?(?: \\([^)]*\\))?[^\\n]{0,80}?requires [^\\n]{0,60}? of '?([a-z][\\w-]+)'?",
                "Mod '?([\\w.-]+)'? requires '?([a-z][\\w-]+)'? "}) {
            Matcher dep = Pattern.compile(rx).matcher(t);
            while (dep.find() && faltando.size() < 6) {
                if (!base.contains(dep.group(2))) faltando.add(dep.group(2) + " (pedido por " + dep.group(1) + ")");
            }
        }
        Matcher missing = Pattern.compile("Mod ID: '([^']+)', Requested by: '([^']+)'.*\\[MISSING\\]").matcher(t);
        while (missing.find() && faltando.size() < 6) faltando.add(missing.group(1) + " (pedido por " + missing.group(2) + ")");
        if (!faltando.isEmpty()) {
            String primeiro = faltando.iterator().next().split(" ")[0];
            r.add(new Problema("Falta um mod", "Algum mod precisa de outro que não está na pasta: "
                    + String.join(", ", faltando) + ". Instale o que falta pela aba Mods (ou tire o mod que pediu).",
                    "buscar-mod", primeiro));
        }
        if (t.contains("requires minecraft") || t.contains("Incompatible mods found")
                || Pattern.compile("requires (?:version )?[^\\n]{0,40}of minecraft").matcher(t).find()) {
            String mod = achar(t, "Mod '?([\\w.-]+)'?[^\\n]{0,80}requires[^\\n]{0,40}minecraft");
            r.add(new Problema("Mod de outra versão", "Um mod" + (mod != null ? " (" + mod + ")" : "")
                    + " é de outra versão do Minecraft. Baixe a versão do mod certa para este Minecraft.", "pasta-mods", null));
        }
        if (t.contains("for invalid dist DEDICATED_SERVER") || t.contains("Attempted to load class net/minecraft/client")
                || t.contains("is only present on the client")) {
            String cls = achar(t, "Attempted to load class ([\\w/$]+)");
            r.add(new Problema("Mod só de cliente", "Um mod que só funciona no jogo (visual, minimapa, menu) foi colocado "
                    + "no servidor" + (cls != null ? " (classe " + cls.replace('/', '.') + ")" : "")
                    + ". Ele pode ficar no seu jogo, mas não no servidor.", "pasta-mods", null));
        }
        if (t.contains("Failed to load level") || t.contains("Exception reading") && t.contains("level.dat")
                || t.contains("Failed to load datapacks")) {
            r.add(new Problema("Problema no mundo", "O mundo não carregou (arquivo corrompido ou de outra versão/mods). "
                    + "Você pode restaurar um backup na aba Loadouts.", "backup", null));
        }
        String suspeito = achar(t, "Suspected Mods?: ([^\\n]+)");
        if (suspeito != null && !suspeito.trim().equalsIgnoreCase("NONE") && r.isEmpty()) {
            r.add(new Problema("Erro em um mod", "O servidor caiu por causa de um erro dentro do mod " + suspeito.trim()
                    + ". Atualize esse mod ou tire ele do servidor.", "pasta-mods", null));
        }
        if (r.isEmpty() && (t.contains("Exception in server tick loop") || t.contains("---- Minecraft Crash Report ----"))) {
            String desc = achar(t, "Description: ([^\\n]+)");
            r.add(new Problema("O servidor travou", "Aconteceu um erro durante o jogo" + (desc != null ? " (" + desc.trim() + ")" : "")
                    + ". Se acontecer de novo, use \"Exportar relatório\" e mande o arquivo para quem te ajuda.", "relatorio", null));
        }
        return r;
    }

    /** Junta as últimas linhas do console e o crash report mais novo desta execução. */
    private String textoDoCrash(File dir) {
        StringBuilder sb = new StringBuilder();
        synchronized (ultimasLinhas) {
            for (String l : ultimasLinhas) sb.append(l).append('\n');
        }
        File[] crs = dir == null ? null : new File(dir, "crash-reports").listFiles((d, n) -> n.endsWith(".txt"));
        if (crs != null) {
            for (File f : crs) {
                if (f.lastModified() >= inicioMs - 5000) {
                    try {
                        sb.append(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)).append('\n');
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return sb.toString();
    }

    /** Mostra, depois de um crash, o que aconteceu e um botão para resolver. */
    private void explicarCrash(int codigo, File dir) {
        List<Problema> ps = diagnosticarCrash(textoDoCrash(dir));
        if (ps.isEmpty()) return;
        for (Problema p : ps) log("DIAGNÓSTICO: " + p.titulo() + " - " + p.explicacao());
        if (AUTOTESTE != null) return;
        Problema p = ps.get(0);
        String botao = switch (p.acao()) {
            case "java" -> "Usar o Java automático";
            case "ram-mais" -> "Aumentar a memória";
            case "ram-menos" -> "Diminuir a memória";
            case "porta" -> "Usar outra porta";
            case "pasta-mods" -> "Abrir a pasta de mods";
            case "buscar-mod" -> "Procurar na aba Mods";
            case "backup" -> "Ir para os backups";
            default -> "Exportar relatório";
        };
        StringBuilder msg = new StringBuilder("<html><div style='width:440px'><b>" + escaparHtml(p.titulo()) + "</b><br><br>"
                + escaparHtml(p.explicacao()));
        for (int i = 1; i < ps.size(); i++) {
            msg.append("<br><br><b>Também:</b> ").append(escaparHtml(ps.get(i).titulo())).append(". ")
                    .append(escaparHtml(ps.get(i).explicacao()));
        }
        msg.append("</div></html>");
        Object[] ops = {botao, "Fechar"};
        int r = JOptionPane.showOptionDialog(this, msg.toString(), "O servidor caiu: o que aconteceu",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, ops, ops[0]);
        if (r != 0) return;
        switch (p.acao()) {
            case "java" -> {
                javaField.setText("");
                toast("Pronto: o app vai escolher o Java certo. Clique em Iniciar.", VERDE);
            }
            case "ram-mais" -> {
                int novo = Math.max((Integer) ramSpin.getValue() + 2048, ramSugerida());
                ramSpin.setValue(Math.min(novo, Math.max(2048, (int) (ramTotalMb() * 0.75))));
                toast("Memória ajustada para " + ramSpin.getValue() + " MB. Clique em Iniciar.", VERDE);
            }
            case "ram-menos" -> {
                ramSpin.setValue(Math.max(1024, Math.min((Integer) ramSpin.getValue() / 2, (int) (ramTotalMb() * 0.5))));
                toast("Memória ajustada para " + ramSpin.getValue() + " MB. Clique em Iniciar.", VERDE);
            }
            case "porta" -> {
                portaSpin.setValue((Integer) portaSpin.getValue() + 1);
                toast("Porta trocada para " + portaSpin.getValue() + ". Clique em Iniciar.", VERDE);
            }
            case "pasta-mods" -> {
                try {
                    Desktop.getDesktop().open(new File(modsField.getText().trim()));
                } catch (Exception e) {
                    log("Não consegui abrir a pasta de mods: " + e.getMessage());
                }
            }
            case "buscar-mod" -> {
                abas.setSelectedIndex(3);
                procurarModPorNome(p.param());
            }
            case "backup" -> abas.setSelectedIndex(5);
            default -> exportarRelatorio();
        }
    }

    // ================================================================== Verificar tudo / relatório

    /** Um item da verificação: nível 0 = ok, 1 = aviso, 2 = problema. */
    record Checagem(int nivel, String item, String detalhe) {
    }

    /** {id do mod, carregador (forge/neoforge/fabric/quilt), restrição de versão do Minecraft} de um .jar. */
    static String[] infoMod(File jar) {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar)) {
            ZipEntry e = z.getEntry("META-INF/neoforge.mods.toml");
            String car = "neoforge";
            if (e == null) {
                e = z.getEntry("META-INF/mods.toml");
                car = "forge";
            }
            if (e != null) {
                String toml = lerTexto(z, e);
                String id = null, mc = null;
                for (String seg : toml.split("(?=\\[\\[)")) {
                    if (id == null && seg.startsWith("[[mods]]")) id = achar(seg, "modId\\s*=\\s*[\"']([^\"']+)[\"']");
                    if (seg.startsWith("[[dependencies") && seg.matches("(?s).*modId\\s*=\\s*[\"']minecraft[\"'].*")) {
                        mc = achar(seg, "versionRange\\s*=\\s*[\"']([^\"']+)[\"']");
                    }
                }
                return new String[]{id, car, mc};
            }
            e = z.getEntry("fabric.mod.json");
            car = "fabric";
            if (e == null) {
                e = z.getEntry("quilt.mod.json");
                car = "quilt";
            }
            if (e != null) {
                String js = lerTexto(z, e);
                String id = achar(js, "\"id\"\\s*:\\s*\"([^\"]+)\"");
                String mc = achar(js, "\"minecraft\"\\s*:\\s*(\"[^\"]*\"|\\[[^\\]]*\\])");
                return new String[]{id, car, mc == null ? null : mc.replace("\"", "").replace("[", "").replace("]", "")};
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    static int compararVersao(String a, String b) {
        String[] x = a.split("[.\\-+]"), y = b.split("[.\\-+]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && x[i].matches("\\d+") ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && y[i].matches("\\d+") ? Integer.parseInt(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    /** Diz se a versão do Minecraft cabe na restrição do mod (faixa Maven do Forge ou regra do Fabric). Na dúvida, true. */
    static boolean versaoCabe(String mc, String regra) {
        if (regra == null || regra.isBlank() || regra.contains("*")) return true;
        regra = regra.trim();
        try {
            if (regra.startsWith("[") || regra.startsWith("(")) {
                for (String faixa : regra.split("(?<=[\\])]),")) {
                    faixa = faixa.trim();
                    boolean incIni = faixa.startsWith("["), incFim = faixa.endsWith("]");
                    String miolo = faixa.substring(1, faixa.length() - 1);
                    if (!miolo.contains(",")) {
                        if (compararVersao(mc, miolo.trim()) == 0) return true;
                        continue;
                    }
                    String ini = miolo.substring(0, miolo.indexOf(',')).trim(), fim = miolo.substring(miolo.indexOf(',') + 1).trim();
                    boolean ok = ini.isEmpty() || (incIni ? compararVersao(mc, ini) >= 0 : compararVersao(mc, ini) > 0);
                    ok = ok && (fim.isEmpty() || (incFim ? compararVersao(mc, fim) <= 0 : compararVersao(mc, fim) < 0));
                    if (ok) return true;
                }
                return false;
            }
            for (String alternativa : regra.split(",|\\|\\|")) {
                boolean ok = true;
                for (String cond : alternativa.trim().split("\\s+")) {
                    if (cond.isEmpty()) continue;
                    Matcher m = Pattern.compile("^(>=|<=|>|<|=|~|\\^)?(.+)$").matcher(cond);
                    if (!m.find()) continue;
                    String op = m.group(1) == null ? "" : m.group(1), v = m.group(2);
                    if (v.endsWith(".x") || v.endsWith(".X")) {
                        ok &= (mc + ".").startsWith(v.substring(0, v.length() - 1));
                        continue;
                    }
                    int c = compararVersao(mc, v);
                    String[] pv = v.split("\\."), pm = mc.split("\\.");
                    boolean mesmaMinor = pv.length >= 2 && pm.length >= 2 && pv[0].equals(pm[0]) && pv[1].equals(pm[1]);
                    switch (op) {
                        case ">=" -> ok &= c >= 0;
                        case ">" -> ok &= c > 0;
                        case "<=" -> ok &= c <= 0;
                        case "<" -> ok &= c < 0;
                        case "~" -> ok &= c >= 0 && mesmaMinor;
                        case "^" -> ok &= c >= 0 && pv[0].equals(pm[0]);
                        default -> ok &= c == 0;
                    }
                }
                if (ok) return true;
            }
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    /** Confere os mods: repetidos, de outro carregador e de outra versão do Minecraft. */
    static List<Checagem> verificarMods(File pasta, int tipo, String mc) {
        List<Checagem> r = new ArrayList<>();
        File[] jars = pasta.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
        if (jars == null) {
            r.add(new Checagem(2, "Mods", "A pasta de mods não existe: " + pasta));
            return r;
        }
        Map<String, List<String>> porId = new TreeMap<>();
        List<String> outroCarregador = new ArrayList<>(), outraVersao = new ArrayList<>();
        for (File j : jars) {
            String[] i = infoMod(j);
            if (i == null || i[0] == null) continue;
            porId.computeIfAbsent(i[0], k -> new ArrayList<>()).add(j.getName());
            boolean cabe = switch (tipo) {
                case 1 -> i[1].equals("forge");
                case 2 -> i[1].equals("neoforge") || i[1].equals("forge");
                case 3 -> i[1].equals("fabric") || i[1].equals("quilt");
                default -> true;
            };
            if (!cabe) outroCarregador.add(j.getName() + " (" + i[1] + ")");
            else if (!mc.isEmpty() && !versaoCabe(mc, i[2])) outraVersao.add(j.getName() + " (pede " + i[2] + ")");
        }
        List<String> repetidos = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : porId.entrySet()) {
            if (e.getValue().size() > 1) repetidos.add(String.join(" e ", e.getValue()));
        }
        r.add(new Checagem(0, "Mods", jars.length + " arquivos na pasta de mods."));
        if (!repetidos.isEmpty()) r.add(new Checagem(2, "Mods repetidos",
                "O mesmo mod aparece mais de uma vez (deixe só a versão mais nova): " + String.join("; ", repetidos)));
        if (!outroCarregador.isEmpty()) r.add(new Checagem(2, "Mods de outro carregador",
                "Estes mods são de outro carregador e não funcionam aqui: " + String.join(", ", outroCarregador)));
        if (!outraVersao.isEmpty()) r.add(new Checagem(1, "Mods de outra versão",
                "Estes mods parecem ser de outra versão do Minecraft: " + String.join(", ", outraVersao)));
        return r;
    }

    /** Botão "Verificar tudo": Java, memória, porta, rede virtual, túnel, mods e espaço em disco. */
    private void verificarTudo() {
        final int t = tipo();
        final String ver = versaoTela();
        final int ram = (Integer) ramSpin.getValue();
        final int porta = (Integer) portaSpin.getValue();
        final String modsTexto = modsField.getText().trim();
        final boolean tunel = tunelChk.isSelected();
        final String javaMan = javaField.getText().trim().replace("\"", "");
        final File base = new File(pastaField.getText().trim().isEmpty() ? pastaBase.getPath() : pastaField.getText().trim());
        toast("Verificando...", AZUL);
        new Thread(() -> {
            List<Checagem> r = checagens(t, ver, ram, porta, modsTexto, tunel, javaMan, base);
            StringBuilder log = new StringBuilder("--- Verificar tudo ---");
            for (Checagem c : r) log.append("\n").append(c.nivel() == 0 ? "OK" : c.nivel() == 1 ? "AVISO" : "PROBLEMA")
                    .append(": ").append(c.item()).append(" - ").append(c.detalhe());
            log(log.toString());
            ultimaVerificacao = r;
            SwingUtilities.invokeLater(() -> mostrarVerificacao(r));
        }, "verificar-tudo").start();
    }

    private volatile List<Checagem> ultimaVerificacao;

    private List<Checagem> checagens(int t, String ver, int ram, int porta, String modsTexto, boolean tunel,
                                     String javaMan, File base) {
        List<Checagem> r = new ArrayList<>();
        if (ver.isEmpty() || ver.equals("null")) {
            r.add(new Checagem(2, "Versão", "Escolha a versão do Minecraft (ou clique em Escolher Minecraft aberto)."));
        } else {
            boolean conhecida;
            synchronized (versoes) {
                conhecida = versoes.isEmpty() || versoes.containsKey(ver);
            }
            r.add(conhecida ? new Checagem(0, "Versão", "Minecraft " + ver + (t == 0 ? "" : " + " + NOMES_CARREGADOR[t]
                    + (forgeField.getText().isBlank() ? " (versão recomendada)" : " " + forgeField.getText().trim())))
                    : new Checagem(2, "Versão", "A versão " + ver + " não existe na lista da Mojang. Confira o número."));
            // Java
            try {
                int exigido = javaExigido(ver);
                boolean exato = t == 1 || t == 2;
                if (!javaMan.isEmpty()) {
                    File f = new File(javaMan);
                    r.add(f.isFile() ? new Checagem(1, "Java", "Você escolheu um Java manual (" + javaMan + "). Este servidor precisa do Java "
                            + exigido + ". Se der erro, deixe o campo vazio.")
                            : new Checagem(2, "Java", "O Java escolhido não existe: " + javaMan));
                } else {
                    int atual = Runtime.version().feature();
                    boolean tem = atual == exigido || (!exato && atual >= exigido);
                    if (!tem) for (File h : acharJavas()) if (majorDe(h) == exigido) tem = true;
                    r.add(tem ? new Checagem(0, "Java", "Java " + exigido + " encontrado.")
                            : new Checagem(1, "Java", "O Java " + exigido + " não está instalado. O app baixa sozinho na primeira vez (uns 45 MB)."));
                }
            } catch (Exception e) {
                r.add(new Checagem(1, "Java", "Não consegui conferir o Java (" + e.getMessage() + ")."));
            }
        }
        // memória
        long total = ramTotalMb();
        long livre = -1;
        try {
            livre = ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory
                    .getOperatingSystemMXBean()).getFreeMemorySize() / 1024 / 1024;
        } catch (Throwable ignored) {
        }
        if (total > 0 && ram > total * 0.85) {
            r.add(new Checagem(2, "Memória", ram + " MB é quase toda a memória do PC (" + total + " MB). Use no máximo "
                    + (total * 3 / 4) + " MB."));
        } else if (livre > 0 && ram > livre + 512) {
            r.add(new Checagem(1, "Memória", "Pediu " + ram + " MB, mas só tem " + livre + " MB livres agora. Feche programas "
                    + "(navegador, Discord) ou diminua a memória."));
        } else if (t != 0 && ram < 4096) {
            r.add(new Checagem(1, "Memória", ram + " MB é pouco para mods. Recomendado: " + ramSugerida() + " MB."));
        } else {
            r.add(new Checagem(0, "Memória", ram + " MB (o PC tem " + total + " MB" + (livre > 0 ? ", " + livre + " livres" : "") + ")."));
        }
        // porta
        if (servidor != null) {
            r.add(new Checagem(0, "Porta", "O servidor já está rodando."));
        } else {
            r.add(portaLivre(porta) ? new Checagem(0, "Porta", "A porta " + porta + " está livre.")
                    : new Checagem(2, "Porta", "A porta " + porta + " está ocupada (outro servidor aberto?). O app vai usar a próxima livre."));
        }
        // rede
        List<String[]> vpns = redesVirtuais();
        if (!vpns.isEmpty()) {
            for (String[] v : vpns) r.add(new Checagem(0, "Rede virtual", v[0] + " ligada: amigos entram por " + v[1] + ":" + porta + "."));
        } else {
            r.add(new Checagem(tunel ? 0 : 1, "Rede virtual", "Nenhuma ligada (NordVPN Meshnet, Radmin...)."
                    + (tunel ? "" : " Sem ela e sem o túnel, só quem está no mesmo Wi-Fi consegue entrar.")));
        }
        if (tunel) {
            boolean conf = new File(PASTA_PLAYIT, "segredo.txt").isFile();
            r.add(new Checagem(0, "Túnel playit.gg", conf ? "Configurado. O endereço aparece quando o servidor ficar online."
                    : "Ligado. Na primeira vez o site do playit.gg abre para você aprovar."));
        }
        // mods
        if (t != 0) r.addAll(verificarMods(new File(modsTexto), t, ver.equals("null") ? "" : ver));
        // disco
        File raiz = base.exists() ? base : base.getAbsoluteFile().getParentFile();
        if (raiz != null) {
            long gb = raiz.getUsableSpace() / 1024 / 1024 / 1024;
            r.add(gb < 2 ? new Checagem(2, "Espaço em disco", "Só " + gb + " GB livres onde ficam os servidores.")
                    : gb < 8 ? new Checagem(1, "Espaço em disco", gb + " GB livres. Mundos e backups crescem: libere espaço se puder.")
                    : new Checagem(0, "Espaço em disco", gb + " GB livres."));
        }
        return r;
    }

    private void mostrarVerificacao(List<Checagem> r) {
        int erros = 0, avisos = 0;
        for (Checagem c : r) {
            if (c.nivel() == 2) erros++;
            if (c.nivel() == 1) avisos++;
        }
        String titulo = erros > 0 ? erros + " problema(s) para resolver" : avisos > 0 ? "Tudo certo, com " + avisos + " aviso(s)"
                : "Tudo certo!";
        StringBuilder sb = new StringBuilder("<html><body style='width:350px'><p style='font-size:13px;margin-bottom:10px'><b>"
                + titulo + "</b></p>");
        for (Checagem c : r) {
            String cor = c.nivel() == 0 ? "#4ade80" : c.nivel() == 1 ? "#f59e0b" : "#ef4444";
            String sim = c.nivel() == 0 ? "✓" : c.nivel() == 1 ? "!" : "✗";
            sb.append("<p style='margin-bottom:7px'><font color='").append(cor).append("'><b>").append(sim).append("  ")
                    .append(escaparHtml(c.item())).append("</b></font><br><font color='#b8c1cc'>")
                    .append(escaparHtml(c.detalhe())).append("</font></p>");
        }
        sb.append("</body></html>");
        JLabel l = new JLabel(sb.toString());
        JScrollPane sp = new JScrollPane(l);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sp.getVerticalScrollBar().setUnitIncrement(16);
        sp.setPreferredSize(new Dimension(500, Math.min(460, l.getPreferredSize().height + 10)));
        JOptionPane.showMessageDialog(this, sp, "Verificar tudo: " + titulo,
                erros > 0 ? JOptionPane.ERROR_MESSAGE : avisos > 0 ? JOptionPane.WARNING_MESSAGE : JOptionPane.INFORMATION_MESSAGE);
    }

    /** Gera um .zip com as informações e os logs para mandar a quem ajuda (sem senhas nem a chave do túnel). */
    private void exportarRelatorio() {
        File desktop = new File(System.getProperty("user.home"), "Desktop");
        String quando = new SimpleDateFormat("yyyy-MM-dd_HH-mm").format(new Date());
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Onde salvar o relatório?");
        fc.setSelectedFile(new File(desktop.isDirectory() ? desktop : new File(System.getProperty("user.home")),
                "Fogueira-relatorio-" + quando + ".zip"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File destino = fc.getSelectedFile();
        if (!destino.getName().toLowerCase(Locale.ROOT).endsWith(".zip")) destino = new File(destino.getPath() + ".zip");
        final File dest = destino;
        final String consoleTxt = console.getText();
        final File dir = dirServidorAtual();
        final int t = tipo();
        final String ver = versaoTela();
        final String info = "Fogueira " + VERSAO_APP + "\n"
                + "Sistema: " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " (" + System.getProperty("os.arch") + ")\n"
                + "Java do app: " + System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + ")\n"
                + "Memória do PC: " + ramTotalMb() + " MB\n\n"
                + "Tipo: " + NOMES_CARREGADOR[t] + "\nMinecraft: " + ver + "\nCarregador: " + forgeField.getText().trim()
                + "\nMemória do servidor: " + ramSpin.getValue() + " MB\nPorta: " + portaSpin.getValue()
                + "\nBedrock: " + bedrockChk.isSelected() + "\nTúnel: " + tunelChk.isSelected()
                + "\nJava manual: " + (javaField.getText().isBlank() ? "(automático)" : javaField.getText().trim())
                + "\nPasta do servidor: " + (dir == null ? "?" : dir.getAbsolutePath()) + "\nStatus: " + statusLabel.getText() + "\n";
        final String mods = modsField.getText().trim();
        toast("Gerando o relatório...", AZUL);
        new Thread(() -> {
            try (ZipOutputStream zo = new ZipOutputStream(new FileOutputStream(dest))) {
                StringBuilder sb = new StringBuilder(info);
                List<Checagem> v = checagens(t, ver, (Integer) ramSpin.getValue(), (Integer) portaSpin.getValue(), mods,
                        tunelChk.isSelected(), javaField.getText().trim(), dir == null ? pastaBase : dir.getParentFile());
                sb.append("\n--- Verificar tudo ---\n");
                for (Checagem c : v) sb.append(c.nivel() == 0 ? "OK" : c.nivel() == 1 ? "AVISO" : "PROBLEMA")
                        .append(": ").append(c.item()).append(" - ").append(c.detalhe()).append('\n');
                List<Problema> ps = diagnosticarCrash(textoDoCrash(dir));
                if (!ps.isEmpty()) {
                    sb.append("\n--- Diagnóstico do último erro ---\n");
                    for (Problema p : ps) sb.append(p.titulo()).append(": ").append(p.explicacao()).append('\n');
                }
                File[] jars = new File(mods).listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
                if (jars != null) {
                    Arrays.sort(jars);
                    sb.append("\n--- Mods do jogo (").append(jars.length).append(") ---\n");
                    for (File j : jars) sb.append(j.getName()).append("  (").append(j.length() / 1024).append(" KB)\n");
                }
                escreverZip(zo, "relatorio.txt", sb.toString());
                escreverZip(zo, "console.txt", consoleTxt);
                if (dir != null) {
                    for (String n : new String[]{"logs/latest.log", "logs/debug.log", "installer.log", "server.properties",
                            "mods-ignorados.txt", "mods-do-app.txt"}) {
                        File f = new File(dir, n);
                        if (f.isFile() && f.length() < 30L * 1024 * 1024) adicionarArquivoZip(zo, f, "servidor/" + n, true);
                    }
                    File[] crs = new File(dir, "crash-reports").listFiles((d, n) -> n.endsWith(".txt"));
                    if (crs != null) {
                        Arrays.sort(crs, Comparator.comparingLong(File::lastModified).reversed());
                        for (int i = 0; i < Math.min(3, crs.length); i++)
                            adicionarArquivoZip(zo, crs[i], "servidor/crash-reports/" + crs[i].getName(), true);
                    }
                }
                SwingUtilities.invokeLater(() -> {
                    toast("Relatório salvo. Mande o arquivo para quem está te ajudando.", VERDE);
                    try {
                        Desktop.getDesktop().open(dest.getParentFile());
                    } catch (Exception ignored) {
                    }
                });
                log("Relatório salvo em " + dest);
            } catch (Exception e) {
                log("Não consegui gerar o relatório: " + e.getMessage());
            }
        }, "relatorio").start();
    }

    private static void escreverZip(ZipOutputStream zo, String nome, String texto) throws IOException {
        zo.putNextEntry(new ZipEntry(nome));
        zo.write(texto.getBytes(StandardCharsets.UTF_8));
        zo.closeEntry();
    }

    private void procurarModPorNome(String nome) {
        modsBuscaField.setText(nome == null ? "" : nome);
        buscarMods();
    }

    // ================================================================== Autoteste (GitHub Actions)

    static final String AUTOTESTE = System.getProperty("mineserver.autoteste");

    /**
     * Modo de teste automático: -Dmineserver.autoteste=tipo:versão[:carregador[:bedrock]].
     * Monta o servidor com downloads reais, espera o "Done", manda stop e sai com 0 (ok) ou 1 (falhou).
     */
    void rodarAutoteste() {
        String[] a = AUTOTESTE.split(":", -1);
        int t = Arrays.asList(TIPOS).indexOf(a[0]);
        if (t < 0) {
            System.out.println("AUTOTESTE: tipo desconhecido " + a[0]);
            System.exit(2);
        }
        String ver = a.length > 1 ? a[1] : "";
        String car = a.length > 2 ? a[2] : "";
        boolean bed = a.length > 3 && a[3].equals("bedrock");
        File base = new File(System.getProperty("user.dir"), "teste-servidores");
        File mods = new File(base, "mods-vazio");
        mods.mkdirs();
        new Thread(() -> {
            long fim = System.currentTimeMillis() + 60_000;
            while (System.currentTimeMillis() < fim) {
                synchronized (versoes) {
                    if (versoes.containsKey(ver) || (ver.equals("ultima") || ver.equals("geyser")) && !versoes.isEmpty()) break;
                }
                dormir(500);
            }
            String verEscolhida = ver;
            if (ver.equals("ultima")) {
                dormir(1500);
                verEscolhida = versaoBox.getItemCount() > 0 ? String.valueOf(versaoBox.getItemAt(0)) : "";
                System.out.println("AUTOTESTE: última versão = " + verEscolhida);
            }
            if (ver.equals("geyser")) {
                try {
                    Object todas = lerJson(baixarTextoUa(urlModrinth("geyser", TIPOS[t], null)));
                    Object gv = caminhoJson(((List<?>) todas).get(0), "game_versions");
                    for (Object o : (List<?>) gv) {
                        String g = String.valueOf(o);
                        if (g.matches("[\\d.]+") && (verEscolhida.equals("geyser") || compararVersao(g, verEscolhida) > 0)) verEscolhida = g;
                    }
                } catch (Exception e) {
                    System.out.println("AUTOTESTE: não consegui ver a versão do Geyser: " + e);
                }
                System.out.println("AUTOTESTE: versão do Geyser = " + verEscolhida);
            }
            final String verFinal = verEscolhida;
            try {
                SwingUtilities.invokeAndWait(() -> {
                    versaoBox.getEditor().setItem(verFinal);
                    tipoBox.setSelectedIndex(t);
                    forgeField.setText(car);
                    modsField.setText(mods.getAbsolutePath());
                    pastaField.setText(base.getAbsolutePath());
                    javaField.setText("");
                    ramSpin.setValue(2048);
                    tunelChk.setSelected(false);
                    bedrockChk.setSelected(bed);
                });
                SwingUtilities.invokeLater(this::iniciar);
                dormir(3000);
            } catch (Exception e) {
                System.out.println("AUTOTESTE: falha ao iniciar: " + e);
                System.exit(1);
            }
            long limite = System.currentTimeMillis() + 25 * 60_000L;
            boolean viuProcesso = false;
            while (System.currentTimeMillis() < limite) {
                Process p = servidor;
                if (p != null) viuProcesso = true;
                if (online && p != null) {
                    System.out.println("AUTOTESTE: OK, servidor " + AUTOTESTE + " ficou online em "
                            + (System.currentTimeMillis() - inicioMs) / 1000 + " s");
                    for (int i = 0; i < 40 && !listaRespondeu; i++) dormir(500);
                    if (!listaRespondeu) {
                        System.out.println("AUTOTESTE: FALHOU, o servidor não respondeu ao \"" + comandoLista()
                                + "\" (contagem de jogadores)");
                        enviar("stop");
                        dormir(15000);
                        System.exit(1);
                    }
                    System.out.println("AUTOTESTE: contagem de jogadores OK (" + jogadores.size() + " online)");
                    File d = dirAtual;
                    if (d != null && tipoServAtual != 0) {
                        System.out.println("AUTOTESTE: mod de skins = " + listaMods(d, "mods-skin.txt"));
                    }
                    enviar("stop");
                    try {
                        if (!p.waitFor(120, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
                    } catch (InterruptedException ignored) {
                    }
                    System.exit(0);
                }
                if (p == null && !rodandoUi()) {
                    System.out.println("AUTOTESTE: FALHOU, o servidor " + AUTOTESTE + (viuProcesso ? " caiu antes de ficar online"
                            : " nem chegou a iniciar") + " (status: " + statusLabel.getText() + ")");
                    System.exit(1);
                }
                if (p != null && !p.isAlive()) {
                    dormir(1500);
                    if (!online) {
                        System.out.println("AUTOTESTE: FALHOU, o servidor " + AUTOTESTE + " fechou com código " + p.exitValue());
                        System.exit(1);
                    }
                }
                dormir(1000);
            }
            System.out.println("AUTOTESTE: FALHOU, passou do tempo limite");
            System.exit(1);
        }, "autoteste").start();
    }

    private boolean rodandoUi() {
        return !iniciarBtn.isEnabled();
    }

    private static void dormir(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    // ================================================================== Compatibilidade e modpacks (2.10)

    private final JLabel avisoTipoLbl = new JLabel();
    private final JLabel bedrockMotivoLbl = new JLabel();
    private final JButton bedrockUsarBtn = new JButton();
    /** Versões do Minecraft que o Geyser mais novo suporta, por carregador ("fabric", "neoforge"). */
    private final Map<String, List<String>> geyserVersoes = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<String> geyserBuscando = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static boolean versaoDeLancamento(String v) {
        return v != null && v.matches("\\d+\\.\\d+(\\.\\d+)?");
    }

    /** Motivo para o tipo de servidor não existir nessa versão do Minecraft (ou null se existe). */
    static String motivoTipoIncompativel(int t, String ver) {
        if (!versaoDeLancamento(ver)) return null;
        if (t == 2 && compararVersao(ver, "1.20.1") < 0)
            return "O NeoForge só existe a partir do Minecraft 1.20.1. Para versões mais antigas, use Forge.";
        if (t == 3 && compararVersao(ver, "1.14") < 0)
            return "O Fabric só existe a partir do Minecraft 1.14. Para versões mais antigas, use Forge.";
        if (t == 1 && compararVersao(ver, "1.5.2") < 0)
            return "O app só monta servidor Forge a partir do Minecraft 1.5.2.";
        return null;
    }

    /** Liga/desliga opções conforme o tipo e a versão, sempre dizendo o porquê. */
    private void atualizarCompatibilidade() {
        int t = tipo();
        String ver = versaoTela();
        boolean ocioso = servidor == null && !pararBtn.isEnabled();
        String motivo = ocioso ? motivoTipoIncompativel(t, ver) : null;
        avisoTipoLbl.setText(motivo == null ? "" : "<html><div style='width:420px'>" + escaparHtml(motivo) + "</div></html>");
        avisoTipoLbl.setVisible(motivo != null);
        if (ocioso) {
            iniciarBtn.setEnabled(motivo == null);
            iniciarBtn.setToolTipText(motivo);
        }
        // Bedrock
        String bm = null;
        String usar = null;
        boolean pode = true;
        if (t == 1) {
            pode = false;
            bm = "Bedrock não funciona com Forge: o Geyser não existe para Forge. Use Vanilla, NeoForge ou Fabric.";
        } else if (t == 0) {
            if (versaoDeLancamento(ver) && !versaoAceitaBedrock(ver)) {
                pode = false;
                bm = "Bedrock precisa do Minecraft 1.20.5 ou mais novo.";
            }
        } else {
            List<String> vs = geyserVersoes.get(TIPOS[t]);
            if (vs == null) {
                buscarVersoesGeyser(TIPOS[t]);
            } else if (!vs.isEmpty() && versaoDeLancamento(ver) && !vs.contains(ver)) {
                pode = false;
                usar = vs.get(vs.size() - 1);
                bm = "No " + NOMES_CARREGADOR[t] + ", o Geyser hoje só funciona no Minecraft " + String.join(", ", vs)
                        + " (versões antigas do Geyser não aceitam o Bedrock atualizado).";
            }
            if (pode) bm = "Blocos e itens de mods aparecem como blocos comuns (ou nem aparecem) para quem joga no Bedrock.";
        }
        if (!ocioso) return;
        if (!pode && bedrockChk.isSelected()) bedrockChk.setSelected(false);
        bedrockChk.setEnabled(pode && ocioso);
        bedrockMotivoLbl.setText(bm == null ? "" : "<html><div style='width:430px'>" + escaparHtml(bm) + "</div></html>");
        bedrockMotivoLbl.setForeground(pode ? COR_SUAVE : AMARELO);
        bedrockMotivoLbl.setVisible(bm != null && (!pode || bedrockChk.isSelected()));
        final String alvo = usar;
        bedrockUsarBtn.setVisible(alvo != null);
        if (alvo != null) bedrockUsarBtn.setText("Mudar para o Minecraft " + alvo);
        bedrockUsarBtn.putClientProperty("alvo", alvo);
    }

    @SuppressWarnings("unchecked")
    private void buscarVersoesGeyser(String loader) {
        if (!geyserBuscando.add(loader)) return;
        new Thread(() -> {
            List<String> r = new ArrayList<>();
            try {
                Object todas = lerJson(baixarTextoUa(urlModrinth("geyser", loader, null)));
                if (todas instanceof List && !((List<Object>) todas).isEmpty()) {
                    Object gv = caminhoJson(((List<Object>) todas).get(0), "game_versions");
                    if (gv instanceof List) for (Object o : (List<Object>) gv) {
                        String g = String.valueOf(o);
                        if (versaoDeLancamento(g)) r.add(g);
                    }
                    r.sort(MineServer::compararVersao);
                }
                geyserVersoes.put(loader, r);
            } catch (Exception e) {
                // sem internet: não bloqueia nada (o erro aparece ao iniciar, com explicação)
                geyserVersoes.put(loader, new ArrayList<>());
            }
            SwingUtilities.invokeLater(this::atualizarCompatibilidade);
        }, "geyser-versoes").start();
    }

    // ---- importar modpack

    /** Importa um modpack: .mrpack (Modrinth), .zip exportado do CurseForge ou Server Pack (.zip com a pasta mods). */
    private void importarModpack() {
        if (servidor != null) {
            toast("Pare o servidor antes de importar um modpack.", AMARELO);
            return;
        }
        JFileChooser fc = new JFileChooser(new File(System.getProperty("user.home"), "Downloads"));
        fc.setDialogTitle("Escolha o modpack (.mrpack do Modrinth ou .zip do CurseForge / Server Pack)");
        fc.setFileFilter(new FileNameExtensionFilter("Modpack (.mrpack, .zip)", "mrpack", "zip"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File arq = fc.getSelectedFile();
        String pasta = pastaField.getText().trim();
        File base = new File(new File(pasta.isEmpty() ? pastaBase.getPath() : pasta), "Modpacks");
        toast("Importando o modpack... pode levar alguns minutos.", AZUL);
        new Thread(() -> {
            try {
                Modpack mp = importarModpackArquivo(arq, base);
                SwingUtilities.invokeLater(() -> aplicarModpack(mp));
            } catch (Exception e) {
                log("Não consegui importar o modpack: " + e.getMessage());
                SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this, "Não consegui importar o modpack:\n"
                        + e.getMessage(), "Importar modpack", JOptionPane.WARNING_MESSAGE));
            }
        }, "importar-modpack").start();
    }

    /** Resultado da importação. tipo -1 = não deu para descobrir. */
    static final class Modpack {
        String nome = "Modpack", mc = "", carregador = "", aviso;
        int tipo = -1;
        File mods;
    }

    private void aplicarModpack(Modpack mp) {
        if (!mp.mc.isEmpty()) versaoBox.getEditor().setItem(mp.mc);
        if (mp.tipo >= 0) tipoBox.setSelectedIndex(mp.tipo);
        forgeField.setText(mp.carregador);
        if (mp.mods != null) modsField.setText(mp.mods.getAbsolutePath());
        atualizarTipo();
        String txt = "Modpack \"" + mp.nome + "\" pronto: Minecraft " + (mp.mc.isEmpty() ? "?" : mp.mc)
                + (mp.tipo > 0 ? " + " + NOMES_CARREGADOR[mp.tipo] + " " + mp.carregador : "")
                + (mp.mods != null ? ", " + Math.max(0, contarMods(mp.mods)) + " mods" : "") + ".";
        log(txt);
        if (mp.aviso != null) {
            JOptionPane.showMessageDialog(this, "<html><div style='width:420px'>" + escaparHtml(txt) + "<br><br>"
                    + escaparHtml(mp.aviso).replace("\n", "<br>") + "</div></html>", "Importar modpack", JOptionPane.WARNING_MESSAGE);
        } else {
            toast(txt + " Clique em Iniciar (ou salve como loadout).", VERDE);
        }
    }

    private static String nomeModpack(String s) {
        String n = s == null ? "" : s.replaceAll("[\\\\/:*?\"<>|]", "").trim();
        return n.isEmpty() ? "Modpack" : n;
    }

    /** Extrai as entradas que começam com prefixo (ex.: "overrides/") para destino, sem sair da pasta. */
    private static int extrairPrefixo(java.util.zip.ZipFile z, String prefixo, File destino) throws IOException {
        Path raiz = destino.toPath().toAbsolutePath().normalize();
        int n = 0;
        for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement();
            if (!e.getName().startsWith(prefixo) || e.isDirectory()) continue;
            String rel = e.getName().substring(prefixo.length());
            if (rel.isEmpty()) continue;
            Path alvo = raiz.resolve(rel).normalize();
            if (!alvo.startsWith(raiz)) continue;
            Files.createDirectories(alvo.getParent());
            try (InputStream in = z.getInputStream(e)) {
                Files.copy(in, alvo, StandardCopyOption.REPLACE_EXISTING);
            }
            n++;
        }
        return n;
    }

    @SuppressWarnings("unchecked")
    Modpack importarModpackArquivo(File arq, File base) throws Exception {
        Modpack mp = new Modpack();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(arq)) {
            ZipEntry idx = z.getEntry("modrinth.index.json");
            ZipEntry man = z.getEntry("manifest.json");
            if (idx != null) {
                Object j = lerJson(lerTexto(z, idx));
                mp.nome = nomeModpack(txt(caminhoJson(j, "name")));
                File jogo = new File(base, mp.nome);
                jogo.mkdirs();
                Object dep = caminhoJson(j, "dependencies");
                mp.mc = Objects.toString(txt(caminhoJson(dep, "minecraft")), "");
                if (caminhoJson(dep, "forge") != null) {
                    mp.tipo = 1;
                    mp.carregador = txt(caminhoJson(dep, "forge"));
                } else if (caminhoJson(dep, "neoforge") != null) {
                    mp.tipo = 2;
                    mp.carregador = txt(caminhoJson(dep, "neoforge"));
                } else if (caminhoJson(dep, "fabric-loader") != null) {
                    mp.tipo = 3;
                    mp.carregador = txt(caminhoJson(dep, "fabric-loader"));
                } else if (caminhoJson(dep, "quilt-loader") != null) {
                    throw new IOException("Modpacks de Quilt ainda não são suportados.");
                } else {
                    mp.tipo = 0;
                }
                Path raiz = jogo.toPath().toAbsolutePath().normalize();
                List<Object> files = (List<Object>) caminhoJson(j, "files");
                int i = 0, total = files == null ? 0 : files.size(), pulados = 0;
                if (files != null) for (Object f : files) {
                    i++;
                    if ("unsupported".equals(txt(caminhoJson(f, "env", "server")))) {
                        pulados++;
                        continue;
                    }
                    String path = txt(caminhoJson(f, "path"));
                    Path alvo = raiz.resolve(path).normalize();
                    if (path == null || !alvo.startsWith(raiz)) continue;
                    Object dls = caminhoJson(f, "downloads");
                    if (!(dls instanceof List) || ((List<Object>) dls).isEmpty()) continue;
                    String sha1 = txt(caminhoJson(f, "hashes", "sha1"));
                    File destino = alvo.toFile();
                    if (destino.isFile() && sha1 != null && sha1(destino).equalsIgnoreCase(sha1)) continue;
                    log("Modpack: baixando " + i + "/" + total + " " + destino.getName());
                    baixarArquivo(txt(((List<Object>) dls).get(0)), destino);
                    if (sha1 != null && !sha1(destino).equalsIgnoreCase(sha1)) {
                        destino.delete();
                        throw new IOException("O arquivo " + destino.getName() + " veio corrompido. Tente de novo.");
                    }
                }
                extrairPrefixo(z, "overrides/", jogo);
                extrairPrefixo(z, "server-overrides/", jogo);
                mp.mods = new File(jogo, "mods");
                mp.mods.mkdirs();
                if (pulados > 0) log("Modpack: " + pulados + " mods só de cliente ficaram de fora.");
                return mp;
            }
            if (man != null) {
                Object j = lerJson(lerTexto(z, man));
                mp.nome = nomeModpack(txt(caminhoJson(j, "name")));
                File jogo = new File(base, mp.nome);
                jogo.mkdirs();
                mp.mc = Objects.toString(txt(caminhoJson(j, "minecraft", "version")), "");
                Object lds = caminhoJson(j, "minecraft", "modLoaders");
                if (lds instanceof List) for (Object l : (List<Object>) lds) {
                    String id = txt(caminhoJson(l, "id"));
                    if (id == null) continue;
                    if (id.startsWith("forge-")) {
                        mp.tipo = 1;
                        mp.carregador = id.substring(6);
                    } else if (id.startsWith("neoforge-")) {
                        mp.tipo = 2;
                        mp.carregador = id.substring(9);
                    } else if (id.startsWith("fabric-")) {
                        mp.tipo = 3;
                        mp.carregador = id.substring(7);
                    }
                    if ("true".equals(txt(caminhoJson(l, "primary")))) break;
                }
                String over = txt(caminhoJson(j, "overrides"));
                extrairPrefixo(z, (over == null ? "overrides" : over) + "/", jogo);
                Object files = caminhoJson(j, "files");
                int nArquivos = files instanceof List ? ((List<Object>) files).size() : 0;
                File inst = acharInstanciaCurseForge(mp.nome);
                if (inst != null && contarMods(new File(inst, "mods")) > 0) {
                    mp.mods = new File(inst, "mods");
                    mp.aviso = "Usei os mods da instância \"" + inst.getName() + "\" que já está instalada no seu CurseForge.";
                } else {
                    mp.mods = new File(jogo, "mods");
                    mp.mods.mkdirs();
                    if (nArquivos > 0) {
                        mp.aviso = "Este .zip do CurseForge não traz os " + nArquivos + " mods, só a lista (o CurseForge "
                                + "não deixa outros programas baixarem sem uma chave deles).\n\nPara resolver, faça um destes:\n"
                                + "1. Instale o modpack no app do CurseForge, abra o jogo e use \"Escolher Minecraft aberto\"; ou\n"
                                + "2. Na página do modpack, baixe o \"Server Pack\" e importe esse .zip aqui.";
                    }
                }
                return mp;
            }
            // Server Pack: um .zip com a pasta mods (às vezes dentro de outra pasta)
            String prefixo = null;
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                String n = en.nextElement().getName();
                int k = n.indexOf("mods/");
                if (k >= 0 && (k == 0 || n.charAt(k - 1) == '/') && n.endsWith(".jar") && n.indexOf('/', k + 5) < 0) {
                    String p = n.substring(0, k);
                    if (prefixo == null || p.length() < prefixo.length()) prefixo = p;
                }
            }
            if (prefixo == null) throw new IOException("Esse arquivo não parece um modpack (não tem modrinth.index.json, "
                    + "manifest.json nem pasta mods).");
            mp.nome = nomeModpack(arq.getName().replaceAll("(?i)\\.(zip|mrpack)$", ""));
            File jogo = new File(base, mp.nome);
            jogo.mkdirs();
            extrairPrefixo(z, prefixo, jogo);
            mp.mods = new File(jogo, "mods");
            // descobre a versão pelas bibliotecas ou pelo nome dos jars
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements() && mp.tipo < 0; ) {
                String n = en.nextElement().getName();
                Matcher m;
                if ((m = Pattern.compile("libraries/net/minecraftforge/forge/(\\d[\\d.]*)-([\\d.]+)/").matcher(n)).find()
                        || (m = Pattern.compile("forge-(\\d[\\d.]*)-([\\d.]+)-(?:installer|universal|server)\\.jar").matcher(n)).find()) {
                    mp.tipo = 1;
                    mp.mc = m.group(1);
                    mp.carregador = m.group(2);
                } else if ((m = Pattern.compile("libraries/net/neoforged/neoforge/([\\d.]+(?:-beta)?)/").matcher(n)).find()
                        || (m = Pattern.compile("neoforge-([\\d.]+(?:-beta)?)-installer\\.jar").matcher(n)).find()) {
                    mp.tipo = 2;
                    mp.carregador = m.group(1);
                    String[] p = mp.carregador.split("\\.");
                    mp.mc = p[0].length() <= 2 && Integer.parseInt(p[0]) < 26 ? "1." + p[0] + (p[1].equals("0") ? "" : "." + p[1])
                            : p[0] + "." + p[1];
                }
            }
            if (mp.tipo < 0) {
                File[] jars = mp.mods.listFiles((d, n) -> n.endsWith(".jar"));
                int forge = 0, fabric = 0, neo = 0;
                if (jars != null) for (File jf : jars) {
                    String[] i = infoMod(jf);
                    if (i == null) continue;
                    if (i[1].equals("forge")) forge++;
                    else if (i[1].equals("neoforge")) neo++;
                    else fabric++;
                }
                mp.tipo = neo > 0 ? 2 : fabric > forge ? 3 : forge > 0 ? 1 : -1;
                mp.aviso = "Não consegui descobrir a versão do Minecraft e do carregador deste Server Pack. "
                        + "Confira a versão na aba Servidor antes de iniciar.";
            }
            return mp;
        }
    }

    /** Procura no CurseForge a instância com esse nome (pasta curseforge/minecraft/Instances). */
    static File acharInstanciaCurseForge(String nome) {
        List<File> raizes = new ArrayList<>();
        raizes.add(new File(System.getProperty("user.home"), "curseforge/minecraft/Instances"));
        raizes.add(new File(System.getProperty("user.home"), "Documents/Curse/Minecraft/Instances"));
        String n = nome.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        for (File r : raizes) {
            File[] ds = r.listFiles(File::isDirectory);
            if (ds == null) continue;
            for (File d : ds) {
                String dn = d.getName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
                if (!n.isEmpty() && (dn.equals(n) || dn.startsWith(n) || n.startsWith(dn))) return d;
            }
        }
        return null;
    }

    // ================================================================== Visual 2.8

    private final JLabel destaqueEndereco = new JLabel("Servidor parado");
    private final JLabel destaqueDica = new JLabel(" ");
    private final JButton destaqueCopiar = new Botao("Copiar", BRASA, null);
    private String destaqueTexto = "";

    private static JLabel rotuloForm(String t) {
        JLabel l = new JLabel(t);
        l.setForeground(new Color(0xB8C1CC));
        return l;
    }

    /** Cartão no topo da aba Servidor com o melhor endereço para os amigos e um botão Copiar grande. */
    private JPanel montarDestaque() {
        JPanel p = new JPanel(new BorderLayout(16, 0));
        p.setBorder(cartao("Endereço para os amigos"));
        destaqueEndereco.setFont(fonteMono(22f).deriveFont(Font.BOLD));
        destaqueEndereco.setForeground(COR_SUAVE);
        destaqueDica.setFont(fonteBase().deriveFont(12.5f));
        destaqueDica.setForeground(COR_SUAVE);
        JPanel textos = new JPanel(new GridLayout(2, 1, 0, 4));
        textos.add(destaqueEndereco);
        textos.add(destaqueDica);
        destaqueCopiar.setEnabled(false);
        destaqueCopiar.setToolTipText("Copia o endereço para mandar aos amigos");
        destaqueCopiar.addActionListener(e -> {
            if (destaqueTexto.isEmpty()) return;
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(destaqueTexto), null);
            toast("Endereço copiado: " + destaqueTexto, VERDE);
        });
        JPanel dir = new JPanel(new GridBagLayout());
        dir.add(destaqueCopiar);
        p.add(textos, BorderLayout.CENTER);
        p.add(dir, BorderLayout.EAST);
        javax.swing.Timer t = new javax.swing.Timer(1500, e -> atualizarDestaque());
        t.start();
        atualizarDestaque();
        return p;
    }

    private static String primeiroEndereco(String s) {
        if (s == null) return null;
        String t = s.trim().split("\\s+")[0];
        return t.matches("[A-Za-z0-9.-]+\\.[A-Za-z0-9-]+(:\\d+)?") ? t : null;
    }

    /** Escolhe o endereço que funciona de mais lugares: túnel, depois rede virtual, depois rede local. */
    private void atualizarDestaque() {
        String end = null, dica;
        if (servidor == null) {
            dica = "Clique em Iniciar servidor. O endereço para os amigos aparece aqui.";
        } else {
            String tunel = primeiroEndereco(tunelField.getText());
            String vpn = vpnField.getText().startsWith("nenhuma") ? null : primeiroEndereco(vpnField.getText());
            String lan = primeiroEndereco(lanField.getText());
            if (tunel != null) {
                end = tunel;
                dica = "Túnel playit.gg: funciona de qualquer internet, sem VPN.";
            } else if (vpn != null) {
                end = vpn;
                java.util.regex.Matcher m = Pattern.compile("\\(([^)]+)\\)").matcher(vpnField.getText());
                dica = "Rede virtual" + (m.find() ? " " + m.group(1) : "") + ": seu amigo precisa estar na mesma rede.";
            } else if (lan != null) {
                end = lan;
                dica = "Só para quem está no mesmo Wi-Fi. Para amigos de fora, ligue o túnel ou uma VPN.";
            } else {
                dica = "Procurando o endereço...";
            }
            if (end != null && !online) dica = "Aguarde o servidor ficar online.  " + dica;
        }
        destaqueTexto = end == null ? "" : end;
        String rot = end == null ? (servidor == null ? "Servidor parado" : "Iniciando...") : end;
        if (!rot.equals(destaqueEndereco.getText())) destaqueEndereco.setText(rot);
        if (!dica.equals(destaqueDica.getText())) destaqueDica.setText(dica);
        destaqueEndereco.setForeground(end != null && online ? VERDE_CLARO : end != null ? COR_TEXTO : COR_SUAVE);
        destaqueCopiar.setEnabled(end != null);
    }

    /** Ícone redondo dos avisos (informação, alerta, erro, pergunta) nas cores do app. */
    static final class IconeAviso implements Icon {
        private final Color cor;
        private final String simbolo;

        IconeAviso(Color cor, String simbolo) {
            this.cor = cor;
            this.simbolo = simbolo;
        }

        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(new Color(cor.getRed(), cor.getGreen(), cor.getBlue(), 45));
            g.fillOval(x, y, 40, 40);
            g.setColor(cor);
            g.fillOval(x + 6, y + 6, 28, 28);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 18));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(simbolo, x + 20 - fm.stringWidth(simbolo) / 2, y + 20 + (fm.getAscent() - fm.getDescent()) / 2);
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return 40;
        }

        @Override
        public int getIconHeight() {
            return 40;
        }
    }

    /** Avisos e confirmações com o visual do app: ícones próprios, fonte maior, faixa verde no topo. */
    static void estilizarDialogos() {
        UIManager.put("OptionPane.informationIcon", new IconeAviso(AZUL, "i"));
        UIManager.put("OptionPane.warningIcon", new IconeAviso(AMARELO, "!"));
        UIManager.put("OptionPane.errorIcon", new IconeAviso(VERMELHO, "×"));
        UIManager.put("OptionPane.questionIcon", new IconeAviso(VERDE, "?"));
        UIManager.put("OptionPane.border", new javax.swing.plaf.BorderUIResource(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(3, 0, 0, 0, BRASA),
                BorderFactory.createEmptyBorder(20, 22, 14, 22))));
        UIManager.put("OptionPane.messageFont", new javax.swing.plaf.FontUIResource(fonteBase().deriveFont(14f)));
        UIManager.put("OptionPane.buttonFont", new javax.swing.plaf.FontUIResource(fonteBase().deriveFont(Font.BOLD, 13f)));
        UIManager.put("OptionPane.messageForeground", COR_TEXTO);
        UIManager.put("OptionPane.buttonMinimumWidth", 96);
        UIManager.put("OptionPane.iconMessageGap", 16);
    }

    // ================================================================== Pacote pros amigos

    /** Mod Fabric que se declara "só servidor" (amigo não precisa). */
    private static boolean soServidorFabric(File jar) {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar)) {
            ZipEntry e = z.getEntry("fabric.mod.json");
            if (e == null) return false;
            return Pattern.compile("\"environment\"\\s*:\\s*\"server\"").matcher(lerTexto(z, e)).find();
        } catch (Exception ignored) {
            return false;
        }
    }

    private void abrirPacoteAmigos() {
        int t = tipo();
        String ver = versaoTela();
        if (ver.isEmpty() || ver.equals("null")) {
            JOptionPane.showMessageDialog(this, "Escolha a versão do Minecraft na aba Servidor primeiro.");
            return;
        }
        File mods = new File(modsField.getText().trim());
        int nMods = t == 0 ? 0 : contarMods(mods);
        JCheckBox visual = new JCheckBox("Incluir os mods só de visual que você usa (minimapa, shaders, FPS...)", true);
        visual.setToolTipText("Não são obrigatórios para entrar, mas deixam o jogo igual ao seu.");
        JCheckBox configs = new JCheckBox("Incluir as configurações do modpack (config, kubejs, defaultconfigs...)", true);
        JCheckBox instalador = new JCheckBox("Incluir o instalador do " + (t == 0 ? "carregador" : NOMES_CARREGADOR[t]), true);
        if (t == 0) {
            visual.setEnabled(false);
            configs.setEnabled(false);
            instalador.setEnabled(false);
            instalador.setSelected(false);
        }
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.add(new JLabel("<html><div style='width:430px'>Gera um <b>.zip</b> para mandar aos seus amigos: tem os mods "
                + "certos, o instalador e um passo a passo simples, com o endereço para entrar.<br><br>"
                + "<font color='#8b96a5'>Minecraft " + escaparHtml(ver) + (t == 0 ? " (sem mods)"
                : " + " + NOMES_CARREGADOR[t] + " " + (forgeField.getText().isBlank() ? "(recomendado)" : escaparHtml(forgeField.getText().trim()))
                + " · " + Math.max(nMods, 0) + " mods na pasta") + "</font></div></html>"));
        p.add(Box.createVerticalStrut(10));
        p.add(visual);
        p.add(configs);
        p.add(instalador);
        int r = JOptionPane.showConfirmDialog(this, p, "Pacote pros amigos", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) return;
        if (t != 0 && nMods < 0) {
            JOptionPane.showMessageDialog(this, "Não achei a pasta de mods: " + mods + "\nEscolha a pasta na aba Servidor.");
            return;
        }
        String base = sanitizarNome(loadoutAtivo != null && !loadoutAtivo.isBlank() ? loadoutAtivo : "Minecraft " + ver);
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Onde salvar o pacote?");
        File desktop = new File(System.getProperty("user.home"), "Desktop");
        fc.setSelectedFile(new File(desktop.isDirectory() ? desktop : new File(System.getProperty("user.home")),
                base + " - pacote pros amigos.zip"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File destino = fc.getSelectedFile();
        if (!destino.getName().toLowerCase(Locale.ROOT).endsWith(".zip")) destino = new File(destino.getPath() + ".zip");
        final File dest = destino;
        final boolean incVisual = visual.isSelected(), incConfigs = configs.isSelected(), incInst = instalador.isSelected();
        final String loaderTela = forgeField.getText().trim();
        final String enderecos = enderecosParaAmigos();
        toast("Montando o pacote... pode levar um minutinho.", AZUL);
        new Thread(() -> {
            try {
                int[] n = montarPacoteAmigos(dest, t, ver, loaderTela, mods, incVisual, incConfigs, incInst, enderecos);
                log("Pacote pros amigos pronto: " + dest + " (" + n[0] + " mods" + (n[1] > 0 ? ", " + n[1]
                        + " só de visual de fora" : "") + ", " + (dest.length() / 1024 / 1024) + " MB).");
                SwingUtilities.invokeLater(() -> {
                    toast("Pacote pronto! Mande o arquivo para os seus amigos.", VERDE);
                    try {
                        Desktop.getDesktop().open(dest.getParentFile());
                    } catch (Exception ignored) {
                    }
                });
            } catch (Exception e) {
                dest.delete();
                log("Não consegui montar o pacote: " + e.getMessage());
                SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this, "Não consegui montar o pacote:\n"
                        + e.getMessage(), "Pacote pros amigos", JOptionPane.WARNING_MESSAGE));
            }
        }, "pacote-amigos").start();
    }

    /** Endereços que valem para quem está fora de casa (túnel, rede virtual, internet) e na mesma rede. */
    private String enderecosParaAmigos() {
        int porta = (Integer) portaSpin.getValue();
        StringBuilder sb = new StringBuilder();
        String tunel = PREFS.get("tunel.endereco", "");
        if (servidor != null && tunelField.getText().contains(".")) tunel = tunelField.getText().split("\\s+")[0];
        if (!tunel.isBlank()) sb.append("     > De qualquer lugar (túnel): ").append(tunel).append("\r\n");
        for (String[] v : redesVirtuais()) {
            sb.append("     > Pela rede virtual ").append(v[0]).append(": ").append(v[1]).append(':').append(porta)
                    .append(v[0].startsWith("NordVPN") ? "   (você precisa estar no Meshnet do NordVPN junto)" : "   (você precisa estar na mesma rede)")
                    .append("\r\n");
        }
        String lan = ipLan();
        if (lan != null) sb.append("     > Na mesma casa / mesmo Wi-Fi: ").append(lan).append(':').append(porta).append("\r\n");
        if (sb.length() == 0) sb.append("     > Peça o endereço para quem passou este pacote.\r\n");
        return sb.toString();
    }

    /** Monta o zip. Devolve {mods incluídos, mods de visual deixados de fora}. */
    private int[] montarPacoteAmigos(File destino, int t, String ver, String loaderTela, File mods, boolean incVisual,
                                     boolean incConfigs, boolean incInst, String enderecos) throws Exception {
        String nomeC = NOMES_CARREGADOR[t];
        String loaderVer = loaderTela;
        if (t != 0 && loaderVer.isEmpty()) {
            try {
                loaderVer = descobrirCarregador(t, ver);
            } catch (Exception e) {
                loaderVer = "";
            }
        }
        File tmp = new File(destino.getPath() + ".montando");
        int incluidos = 0, visuaisFora = 0;
        List<String> foraVisual = new ArrayList<>();
        String nomeInstalador = null;
        String pasta = "Pacote " + sanitizarNome(loadoutAtivo != null && !loadoutAtivo.isBlank() ? loadoutAtivo : "Minecraft " + ver) + "/";
        try (ZipOutputStream zo = new ZipOutputStream(new FileOutputStream(tmp))) {
            if (t != 0) {
                File[] jars = mods.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
                if (jars != null) {
                    Arrays.sort(jars, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                    for (File j : jars) {
                        if (soServidorFabric(j)) continue;
                        boolean visual = soCliente(j.getName()) || soClienteFabric(j);
                        if (visual && !incVisual) {
                            visuaisFora++;
                            foraVisual.add(j.getName());
                            continue;
                        }
                        adicionarArquivoZip(zo, j, pasta + "mods/" + j.getName(), false);
                        incluidos++;
                    }
                }
                if (incConfigs) {
                    File jogo = mods.getAbsoluteFile().getParentFile();
                    for (String nome : PASTAS_PACK) {
                        if (nome.equals("customnpcs")) continue;
                        File o = jogo == null ? null : new File(jogo, nome);
                        if (o != null && o.isDirectory()) adicionarPastaZip(zo, o, pasta + nome + "/");
                    }
                }
                if (incInst) {
                    try {
                        String[] inst = urlInstalador(t, ver, loaderVer);
                        File f = new File(PASTA_PLAYIT.getParentFile(), "instaladores/" + inst[1]);
                        if (!f.isFile()) {
                            log("Pacote: baixando o instalador do " + nomeC + "...");
                            baixarArquivo(inst[0], f);
                        }
                        adicionarArquivoZip(zo, f, pasta + inst[1], false);
                        nomeInstalador = inst[1];
                    } catch (Exception e) {
                        log("Pacote: não consegui incluir o instalador (" + e.getMessage() + "). O passo a passo explica onde baixar.");
                    }
                }
            }
            String txt = textoComoEntrar(t, ver, loaderVer, incluidos, nomeInstalador, enderecos, foraVisual, incConfigs);
            zo.putNextEntry(new ZipEntry(pasta + "COMO ENTRAR.txt"));
            zo.write(("﻿" + txt).getBytes(StandardCharsets.UTF_8));
            zo.closeEntry();
        }
        Files.move(tmp.toPath(), destino.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return new int[]{incluidos, visuaisFora};
    }

    /** {url, nome do arquivo} do instalador do carregador (para o jogo do amigo). */
    @SuppressWarnings("unchecked")
    private String[] urlInstalador(int t, String mc, String loaderVer) throws Exception {
        if (loaderVer == null || loaderVer.isEmpty()) throw new IOException("versão do " + NOMES_CARREGADOR[t] + " desconhecida");
        if (t == 1) {
            String id = mc + "-" + loaderVer;
            return new String[]{FORGE_MAVEN + id + "/forge-" + id + "-installer.jar", "forge-" + id + "-installer.jar"};
        }
        if (t == 2) {
            return new String[]{NEO_MAVEN + loaderVer + "/neoforge-" + loaderVer + "-installer.jar",
                    "neoforge-" + loaderVer + "-installer.jar"};
        }
        String inst = null;
        Object lista = lerJson(baixarTextoUa("https://meta.fabricmc.net/v2/versions/installer"));
        if (lista instanceof List) {
            for (Object o : (List<Object>) lista) {
                if ("true".equals(txt(caminhoJson(o, "stable")))) {
                    inst = txt(caminhoJson(o, "version"));
                    break;
                }
            }
        }
        if (inst == null) throw new IOException("não achei o instalador do Fabric");
        return new String[]{"https://maven.fabricmc.net/net/fabricmc/fabric-installer/" + inst + "/fabric-installer-" + inst + ".jar",
                "fabric-installer-" + inst + ".jar"};
    }

    private static void adicionarArquivoZip(ZipOutputStream zo, File f, String nome, boolean comprimir) throws IOException {
        ZipEntry e = new ZipEntry(nome);
        e.setTime(f.lastModified());
        zo.putNextEntry(e);
        Files.copy(f.toPath(), zo);
        zo.closeEntry();
    }

    private static void adicionarPastaZip(ZipOutputStream zo, File pasta, String prefixo) throws IOException {
        Path o = pasta.toPath();
        Files.walkFileTree(o, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path f, java.nio.file.attribute.BasicFileAttributes a) throws IOException {
                String rel = o.relativize(f).toString().replace('\\', '/');
                if (!rel.endsWith(".lock")) adicionarArquivoZip(zo, f.toFile(), prefixo + rel, true);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static String textoComoEntrar(int t, String ver, String loaderVer, int nMods, String instalador, String enderecos,
                                  List<String> foraVisual, boolean temConfigs) {
        String nomeC = NOMES_CARREGADOR[t];
        String nl = "\r\n";
        StringBuilder s = new StringBuilder();
        s.append("COMO ENTRAR NO SERVIDOR").append(nl).append("=======================").append(nl).append(nl);
        s.append("Versão: Minecraft Java ").append(ver);
        if (t != 0) s.append(" + ").append(nomeC).append(loaderVer.isEmpty() ? "" : " " + loaderVer).append(" (").append(nMods).append(" mods)");
        s.append(nl).append(nl);
        if (t == 0) {
            s.append("1) Abra o Minecraft na versão ").append(ver).append(" (sem mods).").append(nl);
        } else {
            s.append("1) INSTALE O ").append(nomeC.toUpperCase(Locale.ROOT)).append(nl);
            if (instalador != null) {
                s.append("   - Dê dois cliques no arquivo ").append(instalador).append(" (precisa do Java instalado).").append(nl);
            } else {
                s.append("   - Baixe o instalador do ").append(nomeC).append(" para o Minecraft ").append(ver)
                        .append(t == 1 ? " em https://files.minecraftforge.net" : t == 2 ? " em https://neoforged.net" : " em https://fabricmc.net/use/installer/")
                        .append(nl);
            }
            s.append("   - Escolha \"Install client\" e clique em OK.").append(nl);
            s.append("   - Usa TLauncher ou outro launcher? Nele, é só escolher a versão \"").append(ver).append(' ').append(nomeC)
                    .append("\" na lista e pular este passo.").append(nl).append(nl);
            s.append("2) COLOQUE OS MODS").append(nl);
            s.append("   - Abra a pasta do jogo: aperte Windows + R, digite %appdata%\\.minecraft e dê Enter.").append(nl);
            s.append("     (CurseForge: clique com o direito na instância > Open Folder.)").append(nl);
            s.append("   - Se já existir uma pasta \"mods\" lá, mova os arquivos dela para outro lugar antes.").append(nl);
            s.append("   - Copie a pasta \"mods\" deste pacote").append(temConfigs ? " (e as outras pastas, como \"config\")" : "")
                    .append(" para dentro da pasta do jogo. Se perguntar, escolha substituir.").append(nl).append(nl);
            s.append("3) ABRA O JOGO").append(nl);
            s.append("   - No launcher, escolha o perfil ").append(nomeC).append(' ').append(ver).append(" e clique em Jogar.").append(nl).append(nl);
        }
        s.append(t == 0 ? "2" : "4").append(") ENTRE NO SERVIDOR").append(nl);
        s.append("   - Multijogador > Adicionar servidor > cole um destes endereços:").append(nl);
        s.append(enderecos);
        s.append("   - Funciona com Minecraft original ou não original.").append(nl).append(nl);
        if (foraVisual != null && !foraVisual.isEmpty()) {
            s.append("Mods só de visual que não vieram (não fazem falta para entrar):").append(nl);
            for (String n : foraVisual) s.append("  - ").append(n).append(nl);
            s.append(nl);
        }
        s.append("Deu erro de \"mods diferentes\" ao entrar? Confira se a pasta mods ficou exatamente igual à deste pacote.").append(nl);
        s.append(nl).append("Pacote gerado pela Fogueira ").append(VERSAO_APP).append('.').append(nl);
        return s.toString();
    }

    // ================================================================== Aba Jogadores

    private final DefaultListModel<String> onlineModel = new DefaultListModel<>();
    private final JList<String> onlineList = new JList<>(onlineModel);
    private final DefaultListModel<String> whitelistModel = new DefaultListModel<>();
    private final DefaultListModel<String> opsModel = new DefaultListModel<>();
    private final DefaultListModel<String> banidosModel = new DefaultListModel<>();
    private final JCheckBox whitelistChk = new JCheckBox("Só quem está na whitelist pode entrar");
    private final Set<String> opsAtuais = Collections.synchronizedSet(new TreeSet<>(String.CASE_INSENSITIVE_ORDER));
    private final List<JButton> botoesJogador = new ArrayList<>();
    private final JComboBox<String> modoJogadorBox =
            new JComboBox<>(new String[]{"Sobrevivência", "Criativo", "Aventura", "Espectador"});
    private final JLabel onlineVazio = new JLabel("<html><div style='width:330px'><font color='#8b96a5'>"
            + "Ninguém online agora. Quando alguém entrar, aparece aqui e você pode expulsar, banir, dar OP "
            + "ou mudar o modo de jogo com um clique.</font></div></html>");
    private final JPanel onlineCartas = new JPanel(new CardLayout());
    private boolean atualizandoWhitelistChk;

    private JComponent montarAbaJogadores() {
        onlineList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        onlineList.setVisibleRowCount(6);
        onlineList.setFixedCellHeight(34);
        onlineList.setCellRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foco) {
                super.getListCellRendererComponent(l, v, i, sel, foco);
                String n = String.valueOf(v);
                boolean op = opsAtuais.contains(n);
                boolean bedrock = n.startsWith(".");
                setText("<html><b>" + escaparHtml(n) + "</b>"
                        + (op ? "&nbsp;&nbsp;<font color='#f59e0b'>OP</font>" : "")
                        + (bedrock ? "&nbsp;&nbsp;<font color='#60a5fa'>Bedrock</font>" : "") + "</html>");
                setIcon(cabecaDe(n));
                setIconTextGap(10);
                setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
                return this;
            }
        });
        onlineList.addListSelectionListener(e -> atualizarBotoesJogador());
        JScrollPane sc = new JScrollPane(onlineList);
        sc.setPreferredSize(new Dimension(320, 190));
        onlineVazio.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        onlineVazio.setVerticalAlignment(SwingConstants.TOP);
        onlineCartas.setOpaque(false);
        onlineCartas.add(onlineVazio, "vazio");
        onlineCartas.add(sc, "lista");

        JButton kick = new JButton("Expulsar");
        kick.setToolTipText("Tira o jogador do servidor (ele pode voltar)");
        kick.addActionListener(e -> {
            String n = jogadorEscolhido();
            if (n == null) return;
            String motivo = JOptionPane.showInputDialog(this, "Motivo (opcional) para expulsar " + n + ":", "Expulsar",
                    JOptionPane.QUESTION_MESSAGE);
            if (motivo == null) return;
            comandoJogador("kick " + n + (motivo.isBlank() ? "" : " " + motivo.trim()), n + " foi expulso.");
        });
        JButton ban = new JButton("Banir");
        ban.setToolTipText("Expulsa e impede o jogador de voltar (dá para desbanir depois)");
        ban.addActionListener(e -> banirComConfirmacao(jogadorEscolhido()));
        JButton op = new JButton("Dar OP");
        op.setToolTipText("Vira administrador: pode usar comandos como /gamemode e /tp");
        op.addActionListener(e -> {
            String n = jogadorEscolhido();
            if (n == null) return;
            boolean ja = opsAtuais.contains(n);
            comandoJogador((ja ? "deop " : "op ") + n, ja ? n + " não é mais OP." : n + " agora é OP.");
        });
        JButton wl = new JButton("Pôr na whitelist");
        wl.addActionListener(e -> {
            String n = jogadorEscolhido();
            if (n != null) comandoJogador("whitelist add " + n, n + " entrou na whitelist.");
        });
        JButton modo = new JButton("Mudar modo");
        modo.setToolTipText("Muda o modo de jogo do jogador escolhido");
        modo.addActionListener(e -> {
            String n = jogadorEscolhido();
            if (n == null) return;
            String[] ids = {"survival", "creative", "adventure", "spectator"};
            comandoJogador("gamemode " + ids[modoJogadorBox.getSelectedIndex()] + " " + n,
                    n + ": modo " + modoJogadorBox.getSelectedItem() + ".");
        });
        botoesJogador.addAll(List.of(kick, ban, op, wl, modo));
        JPanel acoes = new JPanel(new GridBagLayout());
        acoes.setOpaque(false);
        GridBagConstraints a = new GridBagConstraints();
        a.gridx = 0;
        a.fill = GridBagConstraints.HORIZONTAL;
        a.insets = new Insets(0, 0, 6, 0);
        for (JButton b : List.of(kick, ban, op, wl)) acoes.add(b, a);
        a.insets = new Insets(8, 0, 4, 0);
        acoes.add(modoJogadorBox, a);
        a.insets = new Insets(0, 0, 0, 0);
        acoes.add(modo, a);
        a.weighty = 1;
        acoes.add(Box.createGlue(), a);

        JPanel online = new JPanel(new BorderLayout(10, 0));
        online.setBorder(cartao("Jogadores online (escolha um)"));
        online.add(onlineCartas, BorderLayout.CENTER);
        online.add(acoes, BorderLayout.EAST);

        // ---- listas
        whitelistChk.setToolTipText("Liga ou desliga a whitelist (white-list no server.properties)");
        whitelistChk.addActionListener(e -> {
            if (atualizandoWhitelistChk) return;
            boolean on = whitelistChk.isSelected();
            if (servidor != null) {
                comandoJogador("whitelist " + (on ? "on" : "off"), on ? "Whitelist ligada." : "Whitelist desligada.");
            } else {
                File d = dirServidorAtual();
                if (d == null) {
                    toast("Inicie o servidor uma vez antes de mexer na whitelist.", AMARELO);
                    atualizarListasJogadores();
                    return;
                }
                try {
                    atualizarProps(d, Map.of("white-list", String.valueOf(on), "enforce-whitelist", String.valueOf(on)));
                    toast(on ? "Whitelist ligada." : "Whitelist desligada.", VERDE);
                } catch (IOException ex) {
                    toast("Não consegui mudar a whitelist: " + ex.getMessage(), VERMELHO);
                }
            }
        });
        JPanel listas = new JPanel(new GridLayout(1, 3, 10, 0));
        listas.setOpaque(false);
        listas.add(colunaLista("Whitelist", whitelistModel, "Adicionar", "Remover",
                n -> comandoJogador("whitelist add " + n, n + " entrou na whitelist."),
                n -> comandoJogador("whitelist remove " + n, n + " saiu da whitelist."), whitelistChk));
        listas.add(colunaLista("Administradores (OP)", opsModel, "Dar OP", "Tirar OP",
                n -> comandoJogador("op " + n, n + " agora é OP."),
                n -> comandoJogador("deop " + n, n + " não é mais OP."), null));
        listas.add(colunaLista("Banidos", banidosModel, "Banir", "Desbanir",
                this::banirComConfirmacao,
                n -> comandoJogador("pardon " + n, n + " foi desbanido."), null));
        JPanel cartaoListas = new JPanel(new BorderLayout(0, 6));
        cartaoListas.setBorder(cartao("Listas do servidor"));
        JLabel dica = new JLabel("<html><div style='width:560px'><font color='#8b96a5'>Para mudar as listas o servidor "
                + "precisa estar rodando. Quem joga no Bedrock aparece com um ponto antes do nome (ex.: .Steve).</font></div></html>");
        cartaoListas.add(listas, BorderLayout.CENTER);
        cartaoListas.add(dica, BorderLayout.SOUTH);

        JPanel tudo = new JPanel(new BorderLayout(0, 8));
        tudo.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        tudo.add(online, BorderLayout.NORTH);
        tudo.add(cartaoListas, BorderLayout.CENTER);
        atualizarBotoesJogador();
        return tudo;
    }

    private JPanel colunaLista(String titulo, DefaultListModel<String> modelo, String rotAdd, String rotRem,
                               java.util.function.Consumer<String> add, java.util.function.Consumer<String> rem,
                               JComponent extra) {
        JPanel p = new JPanel(new BorderLayout(0, 4));
        p.setOpaque(false);
        JPanel topo = new JPanel(new GridLayout(0, 1));
        topo.setOpaque(false);
        JLabel t = new JLabel(titulo);
        t.setFont(t.getFont().deriveFont(Font.BOLD));
        topo.add(t);
        if (extra != null) topo.add(extra);
        p.add(topo, BorderLayout.NORTH);
        JList<String> lista = new JList<>(modelo);
        lista.setVisibleRowCount(6);
        JScrollPane sc = new JScrollPane(lista);
        sc.setPreferredSize(new Dimension(160, 120));
        p.add(sc, BorderLayout.CENTER);
        JTextField nome = new JTextField();
        nome.putClientProperty("JTextField.placeholderText", "Nome do jogador");
        JButton b1 = new JButton(rotAdd);
        JButton b2 = new JButton(rotRem);
        Runnable fazerAdd = () -> {
            String n = nome.getText().trim();
            if (!n.matches("[.*]?[A-Za-z0-9_]{1,16}")) {
                toast("Digite um nome de jogador válido.", AMARELO);
                return;
            }
            add.accept(n);
            nome.setText("");
        };
        b1.addActionListener(e -> fazerAdd.run());
        nome.addActionListener(e -> fazerAdd.run());
        b2.addActionListener(e -> {
            String n = lista.getSelectedValue();
            if (n == null) {
                toast("Escolha um nome na lista.", AMARELO);
                return;
            }
            rem.accept(n);
        });
        JPanel baixo = new JPanel(new BorderLayout(0, 4));
        baixo.setOpaque(false);
        baixo.add(nome, BorderLayout.NORTH);
        JPanel bs = new JPanel(new GridLayout(1, 2, 4, 0));
        bs.setOpaque(false);
        bs.add(b1);
        bs.add(b2);
        baixo.add(bs, BorderLayout.SOUTH);
        p.add(baixo, BorderLayout.SOUTH);
        return p;
    }

    private String jogadorEscolhido() {
        String n = onlineList.getSelectedValue();
        if (n == null) toast("Escolha um jogador na lista.", AMARELO);
        return n;
    }

    private void banirComConfirmacao(String n) {
        if (n == null) return;
        String motivo = (String) JOptionPane.showInputDialog(this, "Banir " + n + "? Ele não vai conseguir entrar de novo "
                        + "até ser desbanido.\nMotivo (opcional):", "Banir jogador", JOptionPane.WARNING_MESSAGE,
                null, null, "");
        if (motivo == null) return;
        comandoJogador("ban " + n + (motivo.isBlank() ? "" : " " + motivo.trim()), n + " foi banido.");
    }

    /** Manda o comando ao servidor, mostra no console e relê as listas logo depois. */
    private void comandoJogador(String cmd, String aviso) {
        if (servidor == null || !online) {
            toast(servidor == null ? "Inicie o servidor para fazer isso." : "Espere o servidor terminar de carregar.",
                    AMARELO);
            return;
        }
        log("> " + cmd);
        enviar(cmd);
        toast(aviso, VERDE);
        javax.swing.Timer t = new javax.swing.Timer(900, e -> atualizarListasJogadores());
        t.setRepeats(false);
        t.start();
    }

    private void atualizarBotoesJogador() {
        boolean ok = servidor != null && online && onlineList.getSelectedValue() != null;
        for (JButton b : botoesJogador) b.setEnabled(ok);
        modoJogadorBox.setEnabled(ok);
        String n = onlineList.getSelectedValue();
        if (botoesJogador.size() > 2) botoesJogador.get(2).setText(n != null && opsAtuais.contains(n) ? "Tirar OP" : "Dar OP");
    }

    /** Sincroniza a lista "online" com quem entrou/saiu (chamado pelo relógio, 1x por segundo). */
    private void sincronizarOnline() {
        List<String> atual;
        synchronized (jogadores) {
            atual = new ArrayList<>(jogadores);
        }
        List<String> tela = Collections.list(onlineModel.elements());
        if (!atual.equals(tela)) {
            String sel = onlineList.getSelectedValue();
            onlineModel.clear();
            for (String n : atual) onlineModel.addElement(n);
            if (sel != null && atual.contains(sel)) onlineList.setSelectedValue(sel, false);
        }
        ((CardLayout) onlineCartas.getLayout()).show(onlineCartas, atual.isEmpty() ? "vazio" : "lista");
        atualizarBotoesJogador();
    }

    /** Lê whitelist.json, ops.json, banned-players.json e o white-list do server.properties. */
    @SuppressWarnings("unchecked")
    private void atualizarListasJogadores() {
        File d = dirServidorAtual();
        List<List<String>> r = new ArrayList<>();
        for (String arq : new String[]{"whitelist.json", "ops.json", "banned-players.json"}) {
            List<String> nomes = new ArrayList<>();
            try {
                File f = d == null ? null : new File(d, arq);
                if (f != null && f.isFile()) {
                    Object o = lerJson(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                    if (o instanceof List) {
                        for (Object e : (List<Object>) o) {
                            Object n = caminhoJson(e, "name");
                            if (n != null) nomes.add(String.valueOf(n));
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            nomes.sort(String.CASE_INSENSITIVE_ORDER);
            r.add(nomes);
        }
        boolean wlOn = false;
        try {
            if (d != null) {
                Properties p = new Properties();
                try (Reader rd = new InputStreamReader(new FileInputStream(new File(d, "server.properties")),
                        StandardCharsets.ISO_8859_1)) {
                    p.load(rd);
                }
                wlOn = "true".equals(p.getProperty("white-list"));
            }
        } catch (Exception ignored) {
        }
        final boolean wl = wlOn;
        Runnable ui = () -> {
            DefaultListModel<?>[] ms = {whitelistModel, opsModel, banidosModel};
            for (int i = 0; i < 3; i++) {
                @SuppressWarnings("unchecked")
                DefaultListModel<String> m = (DefaultListModel<String>) ms[i];
                m.clear();
                for (String n : r.get(i)) m.addElement(n);
            }
            opsAtuais.clear();
            opsAtuais.addAll(r.get(1));
            atualizandoWhitelistChk = true;
            whitelistChk.setSelected(wl);
            atualizandoWhitelistChk = false;
            onlineList.repaint();
            atualizarBotoesJogador();
        };
        if (SwingUtilities.isEventDispatchThread()) ui.run();
        else SwingUtilities.invokeLater(ui);
    }

    private static String escaparHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private final Map<String, Icon> cabecas = new java.util.concurrent.ConcurrentHashMap<>();

    /** Rosto da skin de verdade (mc-heads.net, pelo nome); enquanto carrega ou sem internet, o rostinho desenhado. */
    private Icon cabecaDe(String nome) {
        String k = nome.toLowerCase(Locale.ROOT);
        Icon ic = cabecas.get(k);
        if (ic != null) return ic;
        Icon padrao = new CabecaIcone(nome);
        cabecas.put(k, padrao);
        if (nome.matches("[A-Za-z0-9_]{1,16}")) {
            new Thread(() -> {
                try {
                    URLConnection c = new URL("https://mc-heads.net/avatar/" + nome + "/24").openConnection();
                    c.setConnectTimeout(6000);
                    c.setReadTimeout(8000);
                    c.setRequestProperty("User-Agent", "Fogueira/" + VERSAO_APP);
                    java.awt.image.BufferedImage img;
                    try (InputStream in = c.getInputStream()) {
                        img = javax.imageio.ImageIO.read(in);
                    }
                    if (img == null) return;
                    Image esc = img.getWidth() == 24 ? img : img.getScaledInstance(24, 24, Image.SCALE_FAST);
                    cabecas.put(k, new ImageIcon(esc));
                    SwingUtilities.invokeLater(onlineList::repaint);
                } catch (Exception ignored) {
                }
            }, "cabeca").start();
        }
        return padrao;
    }

    /** Rostinho quadrado (estilo Minecraft) com a cor tirada do nome. */
    static class CabecaIcone implements Icon {
        private final Color pele, cabelo;
        private final boolean bedrock;

        CabecaIcone(String nome) {
            int h = nome.toLowerCase(Locale.ROOT).hashCode();
            pele = Color.getHSBColor(0.06f + ((h & 0xff) / 255f) * 0.05f, 0.35f + ((h >> 8 & 0xff) / 255f) * 0.25f,
                    0.55f + ((h >> 16 & 0xff) / 255f) * 0.35f);
            cabelo = Color.getHSBColor(((h >> 4) & 0xff) / 255f, 0.55f, 0.35f + ((h >> 12 & 0xff) / 255f) * 0.3f);
            bedrock = nome.startsWith(".");
        }

        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            int s = 3;
            g.setColor(pele);
            g.fillRect(x, y, 8 * s, 8 * s);
            g.setColor(cabelo);
            g.fillRect(x, y, 8 * s, 2 * s);
            g.fillRect(x, y + 2 * s, s, s);
            g.fillRect(x + 7 * s, y + 2 * s, s, s);
            g.setColor(Color.WHITE);
            g.fillRect(x + s, y + 4 * s, 2 * s, s);
            g.fillRect(x + 5 * s, y + 4 * s, 2 * s, s);
            g.setColor(bedrock ? new Color(0x2563EB) : new Color(0x3B2A6B));
            g.fillRect(x + 2 * s, y + 4 * s, s, s);
            g.fillRect(x + 5 * s, y + 4 * s, s, s);
            g.setColor(pele.darker().darker());
            g.fillRect(x + 3 * s, y + 6 * s, 2 * s, s);
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return 24;
        }

        @Override
        public int getIconHeight() {
            return 24;
        }
    }

    // ================================================================== Splash (tela de abertura)

    static class Splash extends JWindow {
        private static final long serialVersionUID = 1L;
        private static final int W = 620, H = 380, DURACAO = 2800;
        private final long inicio = System.currentTimeMillis();
        private volatile boolean pronto;
        private long prontoEm = -1;
        private Runnable aoTerminar;
        private final javax.swing.Timer timer;
        private final float[][] particulas = new float[46][];
        private final boolean translucido;
        private float progresso;

        Splash() {
            setSize(W, H);
            setLocationRelativeTo(null);
            setIconImages(Arrays.asList(iconeApp(32), iconeApp(64)));
            boolean t = false;
            try {
                GraphicsDevice gd = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
                if (gd.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT)) {
                    setShape(new java.awt.geom.RoundRectangle2D.Float(0, 0, W, H, 26, 26));
                }
                if (gd.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.TRANSLUCENT)) {
                    setOpacity(0f);
                    t = true;
                }
            } catch (Exception ignored) {
            }
            translucido = t;
            Random r = new Random();
            for (int i = 0; i < particulas.length; i++) {
                particulas[i] = new float[]{r.nextFloat() * W, r.nextFloat() * H, 2 + r.nextInt(4),
                        0.25f + r.nextFloat() * 0.8f, r.nextFloat()};
            }
            JComponent tela = new JComponent() {
                private static final long serialVersionUID = 1L;

                @Override
                protected void paintComponent(Graphics g) {
                    desenhar((Graphics2D) g);
                }
            };
            setContentPane(tela);
            timer = new javax.swing.Timer(16, e -> passo());
        }

        void mostrar() {
            setVisible(true);
            timer.start();
        }

        void quandoTerminar(Runnable r) {
            aoTerminar = r;
        }

        void pronto() {
            pronto = true;
        }

        private void passo() {
            long dt = System.currentTimeMillis() - inicio;
            float alvo = Math.min(1f, dt / (float) DURACAO);
            if (!pronto) alvo = Math.min(alvo, 0.86f);
            progresso += (alvo - progresso) * 0.12f;
            if (pronto && progresso > 0.995f && prontoEm < 0) prontoEm = System.currentTimeMillis();
            for (float[] p : particulas) {
                p[1] -= p[3];
                p[0] += (float) Math.sin((dt / 900.0) + p[4] * 6) * 0.25f;
                if (p[1] < -6) {
                    p[1] = H + 6;
                    p[0] = (float) (Math.random() * W);
                }
            }
            if (translucido) {
                float op = Math.min(1f, dt / 350f);
                if (prontoEm > 0) {
                    long fim = System.currentTimeMillis() - prontoEm;
                    op = fim < 280 ? 1f : Math.max(0f, 1f - (fim - 280) / 320f);
                }
                try {
                    setOpacity(op);
                } catch (Exception ignored) {
                }
            }
            repaint();
            if (prontoEm > 0 && System.currentTimeMillis() - prontoEm > (translucido ? 620 : 350)) {
                timer.stop();
                setVisible(false);
                dispose();
                if (aoTerminar != null) aoTerminar.run();
            }
        }

        private static float easeOutBack(float t) {
            t = Math.max(0, Math.min(1, t));
            float c1 = 1.70158f, c3 = c1 + 1;
            return (float) (1 + c3 * Math.pow(t - 1, 3) + c1 * Math.pow(t - 1, 2));
        }

        private void desenhar(Graphics2D g) {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            long dt = System.currentTimeMillis() - inicio;
            float seg = dt / 1000f;

            // fundo
            g.setPaint(new RadialGradientPaint(new java.awt.geom.Point2D.Float(W / 2f, H * 0.38f), W * 0.75f,
                    new float[]{0f, 0.55f, 1f},
                    new Color[]{new Color(0x3A1A0A), new Color(0x1A110C), new Color(0x0C0908)}));
            g.fillRect(0, 0, W, H);

            // grade de pixels no chão
            g.setColor(new Color(251, 146, 60, 10));
            for (int gx = 0; gx < W; gx += 24) g.drawLine(gx, 0, gx, H);
            for (int gy = 0; gy < H; gy += 24) g.drawLine(0, gy, W, gy);

            // partículas
            for (float[] p : particulas) {
                int a = Math.round(40 + 120 * p[4]);
                g.setColor(new Color(253, 186, 116, Math.min(200, a)));
                g.fill(new java.awt.geom.Rectangle2D.Float(p[0], p[1], p[2], p[2]));
            }

            // bloco com brilho, entrando com "pulo" e flutuando
            float entrada = easeOutBack(seg / 0.7f);
            float flutua = (float) Math.sin(seg * 2.2) * 6;
            float tam = 108 * entrada;
            float bx = W / 2f - tam / 2, by = 54 + flutua + (108 - tam) / 2;
            float brilho = 0.55f + 0.25f * (float) Math.sin(seg * 3);
            g.setPaint(new RadialGradientPaint(new java.awt.geom.Point2D.Float(W / 2f, by + tam / 2), 120,
                    new float[]{0f, 1f}, new Color[]{new Color(251, 146, 60, Math.round(90 * brilho)),
                    new Color(251, 146, 60, 0)}));
            g.fillOval(W / 2 - 120, Math.round(by + tam / 2 - 120), 240, 240);
            g.setColor(new Color(0, 0, 0, 70));
            float somb = 70 - flutua * 2;
            g.fill(new java.awt.geom.Ellipse2D.Float(W / 2f - somb / 2, 54 + 108 + 14, somb, 12));
            if (tam > 1) desenharFogueira(g, bx, by, tam, seg);

            // título letra por letra
            String titulo = "FOGUEIRA";
            Font ft = new Font(Font.SANS_SERIF, Font.BOLD, 46);
            for (String nome : new String[]{"Segoe UI Black", "Segoe UI", "Inter", "Helvetica Neue"}) {
                Font f = new Font(nome, Font.BOLD, 46);
                if (!f.getFamily().equals(Font.DIALOG)) {
                    ft = f;
                    break;
                }
            }
            g.setFont(ft);
            FontMetrics fm = g.getFontMetrics();
            int largura = fm.stringWidth(titulo) + (titulo.length() - 1) * 3;
            float cx = W / 2f - largura / 2f;
            int baseY = 236;
            for (int i = 0; i < titulo.length(); i++) {
                String ch = String.valueOf(titulo.charAt(i));
                float t = Math.max(0, Math.min(1, (seg - 0.45f - i * 0.055f) / 0.35f));
                float e = 1 - (float) Math.pow(1 - t, 3);
                if (t > 0) {
                    Graphics2D gl = (Graphics2D) g.create();
                    gl.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, e));
                    float y = baseY + (1 - e) * 22;
                    gl.setColor(new Color(0, 0, 0, 120));
                    gl.drawString(ch, cx + 2, y + 3);
                    gl.setPaint(new GradientPaint(0, baseY - 40, Color.WHITE, 0, baseY, new Color(0xFDBA74)));
                    gl.drawString(ch, cx, y);
                    gl.dispose();
                }
                cx += fm.stringWidth(ch) + 3;
            }

            // subtítulo
            float ts = Math.max(0, Math.min(1, (seg - 1.1f) / 0.5f));
            if (ts > 0) {
                Graphics2D gs = (Graphics2D) g.create();
                gs.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, ts));
                gs.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 15));
                gs.setColor(new Color(0xA7B3C2));
                String s = "O servidor da galera, com um clique";
                gs.drawString(s, W / 2f - gs.getFontMetrics().stringWidth(s) / 2f, baseY + 30);
                gs.dispose();
            }

            // barra de progresso
            int bw = 360, bh = 8, bxp = (W - bw) / 2, byp = H - 62;
            g.setColor(new Color(255, 255, 255, 22));
            g.fillRoundRect(bxp, byp, bw, bh, bh, bh);
            int fill = Math.round(bw * progresso);
            if (fill > 0) {
                g.setPaint(new GradientPaint(bxp, 0, new Color(0xEA580C), bxp + bw, 0, new Color(0xFBBF24)));
                g.fillRoundRect(bxp, byp, fill, bh, bh, bh);
                Graphics2D gb = (Graphics2D) g.create();
                gb.clip(new java.awt.geom.RoundRectangle2D.Float(bxp, byp, fill, bh, bh, bh));
                float sx = bxp + ((dt % 1300) / 1300f) * (bw + 120) - 60;
                gb.setPaint(new GradientPaint(sx - 40, 0, new Color(255, 255, 255, 0), sx, 0,
                        new Color(255, 255, 255, 140), true));
                gb.fillRect(Math.round(sx - 40), byp, 80, bh);
                gb.dispose();
            }
            String[] etapas = {"Acendendo a Fogueira...", "Preparando a interface...",
                    "Carregando suas configurações...", "Procurando versões do Minecraft...", "Pronto!"};
            int idx = prontoEm > 0 || progresso > 0.99f ? 4 : Math.min(3, (int) (progresso * 4));
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.setColor(new Color(0xA7B3C2));
            g.drawString(etapas[idx], bxp, byp - 10);
            String pct = Math.round(progresso * 100) + "%";
            g.drawString(pct, bxp + bw - g.getFontMetrics().stringWidth(pct), byp - 10);
            g.setColor(new Color(0x5B6675));
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            String v = "v" + VERSAO_APP;
            g.drawString(v, W - 18 - g.getFontMetrics().stringWidth(v), H - 16);

            g.setColor(new Color(251, 146, 60, 70));
            g.drawRoundRect(0, 0, W - 1, H - 1, 26, 26);
        }
    }

    // ================================================================== Tema

    /** FlatLaf (se o flatlaf.jar estiver junto) com tema escuro verde; senão, Nimbus escuro. */
    static void configurarTema() {
        try {
            Map<String, String> extras = new HashMap<>();
            extras.put("@accentColor", "#f97316");
            extras.put("@background", "#14110f");
            extras.put("@foreground", "#f2ece6");
            extras.put("Component.arc", "10");
            extras.put("Button.arc", "10");
            extras.put("TextComponent.arc", "10");
            extras.put("CheckBox.arc", "6");
            extras.put("ScrollBar.thumbArc", "999");
            extras.put("ScrollBar.thumbInsets", "2,2,2,2");
            extras.put("ScrollBar.width", "12");
            extras.put("ScrollBar.showButtons", "false");
            extras.put("TabbedPane.tabHeight", "42");
            extras.put("TabbedPane.underlineColor", "#fb923c");
            extras.put("TabbedPane.inactiveUnderlineColor", "#fb923c");
            extras.put("TabbedPane.selectedBackground", "#1e1916");
            extras.put("TabbedPane.hoverColor", "#241d19");
            extras.put("TabbedPane.tabSeparatorsFullHeight", "true");
            extras.put("TextField.background", "#100d0b");
            extras.put("FormattedTextField.background", "#100d0b");
            extras.put("Spinner.background", "#100d0b");
            extras.put("ComboBox.background", "#100d0b");
            extras.put("ComboBox.editableBackground", "#100d0b");
            extras.put("List.background", "#100d0b");
            extras.put("Component.borderColor", "#3a2f27");
            extras.put("Button.background", "#2a221d");
            extras.put("SplitPaneDivider.gripColor", "#4a3c32");
            extras.put("TitlePane.background", "#1a0f09");
            extras.put("TitlePane.inactiveBackground", "#1a0f09");
            Class<?> flat = Class.forName("com.formdev.flatlaf.FlatLaf");
            flat.getMethod("setGlobalExtraDefaults", Map.class).invoke(null, extras);
            LookAndFeel laf = (LookAndFeel) Class.forName("com.formdev.flatlaf.FlatDarkLaf")
                    .getDeclaredConstructor().newInstance();
            JFrame.setDefaultLookAndFeelDecorated(false);
            UIManager.setLookAndFeel(laf);
            temaFlat = true;
            return;
        } catch (Throwable semFlat) {
            // flatlaf.jar não encontrado: usa o Nimbus do próprio Java, em versão escura
        }
        try {
            UIManager.put("control", COR_FUNDO);
            UIManager.put("info", COR_CARTAO);
            UIManager.put("nimbusBase", new Color(0x1B2430));
            UIManager.put("nimbusBlueGrey", new Color(0x2A323D));
            UIManager.put("nimbusFocus", VERDE);
            UIManager.put("nimbusLightBackground", new Color(0x0F1318));
            UIManager.put("nimbusSelectionBackground", new Color(0x15803D));
            UIManager.put("nimbusSelectedText", Color.WHITE);
            UIManager.put("nimbusDisabledText", new Color(0x5B6675));
            UIManager.put("text", COR_TEXTO);
            UIManager.put("textForeground", COR_TEXTO);
            for (UIManager.LookAndFeelInfo i : UIManager.getInstalledLookAndFeels()) {
                if ("Nimbus".equals(i.getName())) {
                    UIManager.setLookAndFeel(i.getClassName());
                    return;
                }
            }
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
        }
    }

    /** Grava o ícone da fogueira como .ico (usado para montar o instalador). */
    static void salvarIco(File destino) throws IOException {
        int[] tams = {16, 24, 32, 48, 64, 128, 256};
        List<byte[]> pngs = new ArrayList<>();
        for (int t : tams) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            javax.imageio.ImageIO.write(iconeApp(t), "png", b);
            pngs.add(b.toByteArray());
        }
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(6 + 16 * tams.length
                + pngs.stream().mapToInt(x -> x.length).sum()).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        bb.putShort((short) 0).putShort((short) 1).putShort((short) tams.length);
        int off = 6 + 16 * tams.length;
        for (int i = 0; i < tams.length; i++) {
            bb.put((byte) (tams[i] >= 256 ? 0 : tams[i])).put((byte) (tams[i] >= 256 ? 0 : tams[i]))
                    .put((byte) 0).put((byte) 0).putShort((short) 1).putShort((short) 32)
                    .putInt(pngs.get(i).length).putInt(off);
            off += pngs.get(i).length;
        }
        for (byte[] png : pngs) bb.put(png);
        Files.write(destino.toPath(), bb.array());
    }

    /** Imagens do instalador (Inno Setup): faixa lateral e ícone pequeno, em 1x e 2x, como .bmp. */
    static void salvarArteInstalador(File dir) throws IOException {
        dir.mkdirs();
        for (int k = 1; k <= 2; k++) {
            int w = 164 * k, h = 314 * k;
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, new Color(0x2A140A), 0, h, new Color(0x0E0B09)));
            g.fillRect(0, 0, w, h);
            g.setPaint(new RadialGradientPaint(new java.awt.geom.Point2D.Float(w / 2f, h * 0.42f), w * 0.9f,
                    new float[]{0f, 1f}, new Color[]{new Color(249, 115, 22, 90), new Color(249, 115, 22, 0)}));
            g.fillRect(0, 0, w, h);
            Random r = new Random(5);
            for (int i = 0; i < 40 * k; i++) {
                float px = r.nextFloat() * w, py = r.nextFloat() * h * 0.8f;
                g.setColor(new Color(r.nextBoolean() ? 0xFB923C : 0xFBBF24));
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.15f + r.nextFloat() * 0.5f));
                float t = (1 + r.nextInt(3)) * k;
                g.fill(new java.awt.geom.Ellipse2D.Float(px, py, t, t));
            }
            g.setComposite(AlphaComposite.SrcOver);
            float tam = 112 * k;
            desenharFogueira(g, w / 2f - tam / 2, h * 0.22f, tam, 0.3f);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 24 * k));
            String t = "FOGUEIRA";
            FontMetrics fm = g.getFontMetrics();
            g.setPaint(new GradientPaint(0, h * 0.68f - 24 * k, Color.WHITE, 0, h * 0.68f, new Color(0xFDBA74)));
            g.drawString(t, w / 2f - fm.stringWidth(t) / 2f, h * 0.68f);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11 * k));
            g.setColor(new Color(0xA8998B));
            String sub = "o servidor da galera";
            g.drawString(sub, w / 2f - g.getFontMetrics().stringWidth(sub) / 2f, h * 0.68f + 20 * k);
            g.dispose();
            javax.imageio.ImageIO.write(img, "bmp", new File(dir, "lateral-" + k + "x.bmp"));
            int p = 55 * k;
            java.awt.image.BufferedImage pq = new java.awt.image.BufferedImage(p, p, java.awt.image.BufferedImage.TYPE_INT_RGB);
            Graphics2D g2 = pq.createGraphics();
            g2.setColor(new Color(0x202020));
            g2.fillRect(0, 0, p, p);
            desenharFogueira(g2, 0, 0, p, 0.3f);
            g2.dispose();
            javax.imageio.ImageIO.write(pq, "bmp", new File(dir, "pequena-" + k + "x.bmp"));
        }
    }

    public static void main(String[] args) {
        String logTeste = System.getProperty("mineserver.autoteste.log");
        if (logTeste != null) {
            try {
                PrintStream ps = new PrintStream(new FileOutputStream(logTeste), true, "UTF-8");
                System.setOut(ps);
                System.setErr(ps);
            } catch (Exception ignored) {
            }
        }
        String arte = System.getProperty("mineserver.gerar-arte-instalador");
        if (arte != null) {
            try {
                salvarArteInstalador(new File(arte));
                System.exit(0);
            } catch (Exception e) {
                e.printStackTrace();
                System.exit(1);
            }
        }
        String ico = System.getProperty("mineserver.gerar-icone");
        if (ico != null) {
            try {
                salvarIco(new File(ico));
                System.out.println("Ícone salvo em " + ico);
                System.exit(0);
            } catch (Exception e) {
                e.printStackTrace();
                System.exit(1);
            }
        }
        System.setProperty("awt.useSystemAAFontSettings", "on");
        System.setProperty("swing.aatext", "true");
        configurarTema();
        estilizarDialogos();
        SwingUtilities.invokeLater(() -> {
            Splash splash = new Splash();
            splash.mostrar();
            javax.swing.Timer t = new javax.swing.Timer(450, null);
            t.addActionListener(e -> {
                t.stop();
                MineServer app = new MineServer();
                splash.quandoTerminar(() -> {
                    app.setVisible(true);
                    app.toFront();
                    if (AUTOTESTE != null) {
                        app.rodarAutoteste();
                        return;
                    }
                    SwingUtilities.invokeLater(() -> app.abrirSeletor(true));
                    javax.swing.Timer at = new javax.swing.Timer(6000, ev -> app.procurarAtualizacao(false));
                    at.setRepeats(false);
                    at.start();
                });
                splash.pronto();
            });
            t.start();
        });
    }
}
