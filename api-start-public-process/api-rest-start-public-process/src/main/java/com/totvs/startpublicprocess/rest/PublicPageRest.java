package com.totvs.startpublicprocess.rest;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.json.Json;
import javax.json.JsonObject;
import javax.json.JsonObjectBuilder;
import javax.json.JsonReader;
import javax.json.JsonValue;
import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.servlet.http.HttpServletRequest;


import oauth.signpost.OAuthConsumer;
import oauth.signpost.basic.DefaultOAuthConsumer;

/**
 * API publica (sem login) que abre UMA solicitacao do processo de triagem PCD.
 *
 * Seguranca:
 *  - empresa, processo e responsavel sao FIXOS aqui (o navegador nao escolhe);
 *  - so os campos conhecidos sao aceitos, validados e limitados em tamanho;
 *  - campo isca (honeypot) e limite de envios por IP;
 *  - dados de saude NAO sao gravados em log;
 *  - erros ao usuario sao genericos.
 */
@Path("/")
public class PublicPageRest {

    private static final Logger LOG = Logger.getLogger(PublicPageRest.class.getName());

    // ===================== CONFIGURACAO FIXA =====================
    private static final long TENANT_ID = 1L;
    private static final String PROCESS_ID = "triagem_pcd";
    /** Codigo do usuario que recebe a solicitacao (HOMOLOGACAO). Em producao, definir o responsavel correto. */
    private static final String TARGET_ASSIGNEE = "admdigital";
    private static final int TARGET_STATE = 0; // 0 = proxima atividade padrao

    /** true = as respostas de erro mostram detalhes tecnicos [DIAG ...]. Em PRODUCAO deixar false. */
    private static final boolean DIAGNOSTICO = true;
    /** ID da pasta do GED onde os videos sao gravados (pasta "PCD - Videos"). TROCAR pelo numero real. */
    private static final String PASTA_VIDEOS_ID = "700302";
    private static final long MAX_VIDEO_BYTES = 100L * 1024L * 1024L; // 100 MB (ajustar apos testes)
    private static final Set<String> EXT_VIDEO = new HashSet<String>(Arrays.asList("mp4", "mov", "webm"));

    private static final int MAX_BODY = 20000;
    private static final int LIMITE_POR_IP_HORA = 30; // cada envio usa ate 3 chamadas (2 videos + dados)
    private static final int LIMITE_GERAL_HORA = 600;
    private static final long UMA_HORA = 3600000L;

    private static final Set<String> TIPOS = new HashSet<String>(
            Arrays.asList("Física", "Auditiva", "Visual", "Mental", "Múltipla"));
    private static final Set<String> ORIGENS = new HashSet<String>(
            Arrays.asList("Congênita", "Doença", "Pós-operatório", "Acidente comum", "Acidente de trabalho"));

    private static final Map<String, long[]> ENVIOS_POR_IP = new ConcurrentHashMap<String, long[]>();
    private static final long[] GERAL = new long[] { 0L, 0L }; // {inicioJanela, contagem}

    @GET
    @Path("/version")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getVersion() {
        return Response.ok("\"1.0.0\"").build();
    }

    @POST
    @Path("/pcd/enviar")
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.APPLICATION_JSON)
    public Response enviar(String body, @Context HttpServletRequest request) {
        try {
            if (body == null || body.length() > MAX_BODY) {
                return resposta(400, false, "Dados invalidos.", null);
            }

            JsonObject json;
            try (JsonReader reader = Json.createReader(new StringReader(body))) {
                json = reader.readObject();
            } catch (Exception e) {
                return resposta(400, false, "Dados invalidos.", null);
            }

            // campo isca: se preenchido, e robo. Finge sucesso e nao faz nada.
            if (!texto(json, "website", 100).isEmpty()) {
                return resposta(200, true, "Enviado.", null);
            }

            if (!permitido(ip(request))) {
                return resposta(429, false, "Muitas tentativas. Tente novamente mais tarde.", null);
            }

            String nome = texto(json, "nomeCompleto", 150);
            String funcao = texto(json, "funcao", 100);
            String cpf = texto(json, "cpf", 20).replaceAll("\\D", "");
            String whatsapp = texto(json, "whatsapp", 20);
            String tipo = texto(json, "tipoDeficiencia", 20);
            String origem = texto(json, "origemDeficiencia", 30);
            String dificuldades = texto(json, "dificuldades", 2000);
            String queixa = texto(json, "queixaSaude", 2000);
            String ciencia = texto(json, "ciencia", 3);
            String videoRef = texto(json, "videoRef", 80);
            String videoRef2 = texto(json, "videoRef2", 80);

            if (nome.length() < 3) {
                return resposta(400, false, "Informe o nome completo.", null);
            }
            if (!cpfValido(cpf)) {
                return resposta(400, false, "Informe um CPF valido.", null);
            }
            if (whatsapp.replaceAll("\\D", "").length() < 10) {
                return resposta(400, false, "Informe o WhatsApp com DDD.", null);
            }
            if (!TIPOS.contains(tipo)) {
                return resposta(400, false, "Selecione o tipo de deficiencia.", null);
            }
            if (!ORIGENS.contains(origem)) {
                return resposta(400, false, "Selecione a origem da deficiencia.", null);
            }
            if (!"Sim".equals(ciencia)) {
                return resposta(400, false, "E necessario declarar ciencia e autorizar.", null);
            }

            Properties cfg = carregarCredenciais();
            String videoId = validarVideoRef(videoRef, cfg);
            if (videoId == null) {
                return resposta(400, false, "Envie o video antes de concluir.", null);
            }
            String videoId2 = null;
            if (!videoRef2.isEmpty()) {
                videoId2 = validarVideoRef(videoRef2, cfg);
                if (videoId2 == null) {
                    return resposta(400, false, "Video 2 invalido. Envie novamente.", null);
                }
            }
            String linkBase = cfg.getProperty("base.url") + "/portal/p/1/ecm/document/";
            String comentario = "Videos enviados pelo colaborador (pasta PCD - Videos). "
                    + "Video 1: documento " + videoId + " - " + linkBase + videoId;
            if (videoId2 != null && !videoId2.equals(videoId)) {
                comentario += " | Video 2: documento " + videoId2 + " - " + linkBase + videoId2;
            }

            SimpleDateFormat fmt = new SimpleDateFormat("dd/MM/yyyy HH:mm");
            fmt.setTimeZone(TimeZone.getTimeZone("America/Bahia"));

            JsonObjectBuilder campos = Json.createObjectBuilder()
                    .add("nomeCompleto", nome)
                    .add("funcao", funcao)
                    .add("cpf", formatarCpf(cpf))
                    .add("whatsapp", whatsapp)
                    .add("tipoDeficiencia", tipo)
                    .add("origemDeficiencia", origem)
                    .add("dificuldades", dificuldades)
                    .add("queixaSaude", queixa)
                    .add("ciencia", ciencia)
                    .add("dataEnvio", fmt.format(new Date()));

            String payload = Json.createObjectBuilder()
                    .add("targetState", TARGET_STATE)
                    .add("targetAssignee", TARGET_ASSIGNEE)
                    .add("subProcessTargetState", 0)
                    .add("comment", comentario)
                    .add("formFields", campos)
                    .build().toString();

            return iniciarProcesso(payload, cfg);

        } catch (Exception e) {
            // sem dados do formulario no log
            LOG.log(Level.SEVERE, "Falha inesperada ao enviar triagem PCD: " + e.getClass().getName());
            return resposta(500, false, "Nao foi possivel concluir o envio." + diag(e.getClass().getName() + ": " + String.valueOf(e.getMessage())), null);
        }
    }

    /**
     * Recebe o video (corpo = bytes do arquivo), grava no GED do Fluig e devolve uma referencia assinada
     * (videoRef) que o formulario envia junto com os dados em /pcd/enviar.
     */
    @POST
    @Path("/pcd/video")
    @Consumes(MediaType.WILDCARD)
    @Produces(MediaType.APPLICATION_JSON)
    public Response video(@QueryParam("ext") String ext, InputStream in, @Context HttpServletRequest request) {
        HttpURLConnection conn = null;
        try {
            if ("0".equals(PASTA_VIDEOS_ID)) {
                return resposta(500, false, "Envio de video ainda nao configurado." + diag("PASTA_VIDEOS_ID nao definido"), null);
            }
            String e = ext == null ? "" : ext.toLowerCase().replaceAll("[^a-z0-9]", "");
            if (!EXT_VIDEO.contains(e)) {
                return resposta(400, false, "Formato de video nao aceito. Use MP4, MOV ou WEBM.", null);
            }
            long tam = -1L;
            try {
                tam = Long.parseLong(request.getHeader("Content-Length"));
            } catch (Exception ignore) {
                tam = -1L;
            }
            if (tam < 1024L) {
                return resposta(400, false, "Arquivo de video invalido.", null);
            }
            if (tam > MAX_VIDEO_BYTES) {
                return resposta(413, false, "Video muito grande. O limite e de " + (MAX_VIDEO_BYTES / (1024L * 1024L)) + " MB.", null);
            }
            if (!permitido(ip(request))) {
                return resposta(429, false, "Muitas tentativas. Tente novamente mais tarde.", null);
            }

            byte[] cab = new byte[12];
            int lidos = 0;
            while (lidos < cab.length) {
                int n = in.read(cab, lidos, cab.length - lidos);
                if (n < 0) {
                    break;
                }
                lidos += n;
            }
            if (lidos < cab.length || !assinaturaVideo(cab, e)) {
                return resposta(400, false, "O arquivo nao parece ser um video valido.", null);
            }

            SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMddHHmmss");
            fmt.setTimeZone(TimeZone.getTimeZone("America/Bahia"));
            String nomeArq = "pcd-" + fmt.format(new Date()) + "-" + aleatorio(6) + "." + e;
            String mime = "mp4".equals(e) ? "video/mp4" : ("mov".equals(e) ? "video/quicktime" : "video/webm");

            Properties cfg = carregarCredenciais();
            OAuthConsumer consumer = novoConsumer(cfg);
            String base = cfg.getProperty("base.url");

            // ---- passo 1: envia o arquivo (multipart, em fluxo, sem carregar tudo na memoria) ----
            String limite = "----pcd" + aleatorio(16);
            byte[] prefixo = ("--" + limite + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + nomeArq
                    + "\"\r\nContent-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
            byte[] sufixo = ("\r\n--" + limite + "--\r\n").getBytes(StandardCharsets.UTF_8);

            conn = (HttpURLConnection) new URL(base + "/ecm/upload").openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(600000);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + limite);
            conn.setRequestProperty("Accept", "application/json");
            conn.setDoInput(true);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode((long) prefixo.length + tam + (long) sufixo.length);
            consumer.sign(conn);

            OutputStream out = conn.getOutputStream();
            out.write(prefixo);
            out.write(cab, 0, cab.length);
            long faltam = tam - cab.length;
            byte[] buf = new byte[65536];
            while (faltam > 0) {
                int n = in.read(buf, 0, (int) Math.min((long) buf.length, faltam));
                if (n < 0) {
                    throw new java.io.IOException("envio do video interrompido");
                }
                out.write(buf, 0, n);
                faltam -= n;
            }
            out.write(sufixo);
            out.flush();
            out.close();

            int code = conn.getResponseCode();
            String resp = lerTudo(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            conn.disconnect();
            conn = null;
            if (code < 200 || code >= 300) {
                LOG.log(Level.WARNING, "Fluig recusou o upload do video. HTTP " + code);
                return resposta(502, false, "Nao foi possivel enviar o video." + diag("upload HTTP " + code + ": " + corta(resp, 300)), null);
            }

            // ---- passo 2: cria o documento na pasta do GED ----
            String corpo = Json.createObjectBuilder()
                    .add("description", nomeArq)
                    .add("parentId", PASTA_VIDEOS_ID)
                    .add("attachments", Json.createArrayBuilder()
                            .add(Json.createObjectBuilder().add("fileName", nomeArq)))
                    .build().toString();

            conn = (HttpURLConnection) new URL(base + "/api/public/ecm/document/createDocument").openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(120000);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json");
            conn.setDoInput(true);
            conn.setDoOutput(true);
            consumer.sign(conn);
            OutputStream o2 = conn.getOutputStream();
            o2.write(corpo.getBytes(StandardCharsets.UTF_8));
            o2.flush();
            o2.close();

            int code2 = conn.getResponseCode();
            String resp2 = lerTudo(code2 >= 400 ? conn.getErrorStream() : conn.getInputStream());
            if (code2 < 200 || code2 >= 300) {
                LOG.log(Level.WARNING, "Fluig recusou a criacao do documento do video. HTTP " + code2);
                return resposta(502, false, "Nao foi possivel enviar o video." + diag("createDocument HTTP " + code2 + ": " + corta(resp2, 300)), null);
            }

            String docId = extrairIdDocumento(resp2);
            if (docId == null) {
                return resposta(502, false, "Nao foi possivel enviar o video." + diag("createDocument sem id: " + corta(resp2, 300)), null);
            }

            String ref = docId + "-" + assinar(cfg.getProperty("consumer.secret"), docId);
            String json = Json.createObjectBuilder().add("ok", true).add("mensagem", "Video recebido.").add("videoRef", ref)
                    .build().toString();
            return Response.status(200).type(MediaType.APPLICATION_JSON).entity(json).build();

        } catch (Exception e) {
            LOG.log(Level.WARNING, "Falha no envio do video: " + e.getClass().getName());
            return resposta(500, false, "Nao foi possivel enviar o video." + diag(e.getClass().getName() + ": " + String.valueOf(e.getMessage())), null);
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignore) {
                }
            }
        }
    }

    /** Le as credenciais OAuth gravadas no pacote pelo build (GitHub Secrets). Nada fica no codigo-fonte. */
    private static Properties carregarCredenciais() throws Exception {
        Properties p = new Properties();
        InputStream in = PublicPageRest.class.getClassLoader().getResourceAsStream("fluig-oauth.properties");
        if (in == null) {
            throw new IllegalStateException("fluig-oauth.properties ausente no pacote");
        }
        try {
            p.load(in);
        } finally {
            in.close();
        }
        String[] chaves = { "base.url", "consumer.key", "consumer.secret", "token", "token.secret" };
        for (String c : chaves) {
            String v = p.getProperty(c);
            if (v == null || v.trim().isEmpty()) {
                throw new IllegalStateException("credencial ausente: " + c);
            }
            p.setProperty(c, v.trim());
        }
        return p;
    }

    private Response iniciarProcesso(String payload, Properties cfg) throws Exception {
        HttpURLConnection conn = null;
        try {
            OAuthConsumer consumer = novoConsumer(cfg);

            URL url = new URL(cfg.getProperty("base.url") + "/process-management/api/v2/processes/" + PROCESS_ID + "/start");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json");
            conn.setDoInput(true);
            conn.setDoOutput(true);

            consumer.sign(conn);

            OutputStream out = conn.getOutputStream();
            out.write(payload.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.close();

            int code = conn.getResponseCode();
            String resp = lerTudo(code >= 400 ? conn.getErrorStream() : conn.getInputStream());

            if (code >= 200 && code < 300) {
                String protocolo = null;
                try (JsonReader r = Json.createReader(new StringReader(resp))) {
                    JsonObject o = r.readObject();
                    JsonValue v = o.get("processInstanceId");
                    if (v != null && v.getValueType() != JsonValue.ValueType.NULL) {
                        protocolo = v.toString().replace("\"", "");
                    }
                } catch (Exception ignore) {
                    // resposta sem processInstanceId: segue sem protocolo
                }
                return resposta(200, true, "Enviado com sucesso.", protocolo);
            }

            // registra apenas codigo e inicio da resposta de erro (sem dados do formulario)
            LOG.log(Level.WARNING, "Fluig recusou o inicio do processo. HTTP " + code + " - "
                    + (resp.length() > 300 ? resp.substring(0, 300) : resp));
            return resposta(502, false, "Nao foi possivel concluir o envio." + diag("Fluig HTTP " + code + ": " + corta(resp, 300)), null);

        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignore) {
                }
            }
        }
    }

    // ===================== video: utilitarios =====================

    private static String diag(String texto) {
        return DIAGNOSTICO ? " [DIAG " + texto + "]" : "";
    }

    private static String corta(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static OAuthConsumer novoConsumer(Properties cfg) {
        OAuthConsumer consumer = new DefaultOAuthConsumer(cfg.getProperty("consumer.key"), cfg.getProperty("consumer.secret"));
        consumer.setTokenWithSecret(cfg.getProperty("token"), cfg.getProperty("token.secret"));
        return consumer;
    }

    private static final SecureRandom ALEATORIO = new SecureRandom();

    private static String aleatorio(int n) {
        String alfabeto = "0123456789abcdef";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(alfabeto.charAt(ALEATORIO.nextInt(alfabeto.length())));
        }
        return sb.toString();
    }

    /** Confere os primeiros bytes do arquivo (nao confia so na extensao). */
    private static boolean assinaturaVideo(byte[] c, String ext) {
        if ("webm".equals(ext)) {
            return (c[0] & 0xFF) == 0x1A && (c[1] & 0xFF) == 0x45 && (c[2] & 0xFF) == 0xDF && (c[3] & 0xFF) == 0xA3;
        }
        String tipo = new String(c, 4, 4, StandardCharsets.ISO_8859_1);
        return "ftyp".equals(tipo) || "moov".equals(tipo) || "mdat".equals(tipo)
                || "free".equals(tipo) || "wide".equals(tipo) || "skip".equals(tipo);
    }

    /** Le o id do documento da resposta do createDocument (content.documentId ou content.id). */
    private static String extrairIdDocumento(String resp) {
        try (JsonReader r = Json.createReader(new StringReader(resp))) {
            JsonObject raiz = r.readObject();
            JsonValue c = raiz.get("content");
            if (c == null || c.getValueType() != JsonValue.ValueType.OBJECT) {
                return null;
            }
            JsonObject conteudo = (JsonObject) c;
            JsonValue v = conteudo.get("documentId");
            if (v == null || v.getValueType() == JsonValue.ValueType.NULL) {
                v = conteudo.get("id");
            }
            if (v == null || v.getValueType() == JsonValue.ValueType.NULL) {
                return null;
            }
            String id = v.toString().replace("\"", "").trim();
            return id.matches("\\d{1,12}") ? id : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String assinar(String segredo, String dado) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(segredo.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] r = mac.doFinal(dado.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            sb.append(String.format("%02x", r[i] & 0xFF));
        }
        return sb.toString();
    }

    /** Valida a referencia devolvida por /pcd/video. Retorna o id do documento ou null. */
    private static String validarVideoRef(String ref, Properties cfg) {
        try {
            if (ref == null) {
                return null;
            }
            int i = ref.indexOf('-');
            if (i < 1 || i == ref.length() - 1) {
                return null;
            }
            String id = ref.substring(0, i);
            String esperado = assinar(cfg.getProperty("consumer.secret"), id);
            boolean igual = MessageDigest.isEqual(esperado.getBytes(StandardCharsets.UTF_8),
                    ref.substring(i + 1).getBytes(StandardCharsets.UTF_8));
            return (igual && id.matches("\\d{1,12}")) ? id : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ===================== utilitarios =====================

    private static Response resposta(int status, boolean ok, String mensagem, String protocolo) {
        JsonObjectBuilder b = Json.createObjectBuilder().add("ok", ok).add("mensagem", mensagem);
        if (protocolo != null) {
            b.add("protocolo", protocolo);
        }
        return Response.status(status).type(MediaType.APPLICATION_JSON).entity(b.build().toString()).build();
    }

    private static String texto(JsonObject o, String campo, int max) {
        JsonValue v = o.get(campo);
        if (v == null || v.getValueType() != JsonValue.ValueType.STRING) {
            return "";
        }
        String s = o.getString(campo);
        // remove caracteres de controle (mantem quebra de linha) e espacos nas pontas
        s = s.replaceAll("[\\p{Cntrl}&&[^\\n\\r]]", "").trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String lerTudo(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        in.close();
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String ip(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.trim().isEmpty()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    /** Limite simples em memoria: por IP e geral, por hora. */
    private static boolean permitido(String ip) {
        long agora = System.currentTimeMillis();
        synchronized (GERAL) {
            if (agora - GERAL[0] > UMA_HORA) {
                GERAL[0] = agora;
                GERAL[1] = 0;
            }
            if (GERAL[1] >= LIMITE_GERAL_HORA) {
                return false;
            }
            long[] e = ENVIOS_POR_IP.get(ip);
            if (e == null || agora - e[0] > UMA_HORA) {
                e = new long[] { agora, 0L };
                ENVIOS_POR_IP.put(ip, e);
            }
            if (e[1] >= LIMITE_POR_IP_HORA) {
                return false;
            }
            e[1]++;
            GERAL[1]++;
            if (ENVIOS_POR_IP.size() > 5000) {
                ENVIOS_POR_IP.clear();
            }
        }
        return true;
    }

    private static String formatarCpf(String c) {
        return c.substring(0, 3) + "." + c.substring(3, 6) + "." + c.substring(6, 9) + "-" + c.substring(9);
    }

    private static boolean cpfValido(String c) {
        if (c == null || c.length() != 11 || c.matches("(\\d)\\1{10}")) {
            return false;
        }
        for (int t = 9; t < 11; t++) {
            int soma = 0;
            for (int i = 0; i < t; i++) {
                soma += (c.charAt(i) - '0') * (t + 1 - i);
            }
            int dv = (soma * 10) % 11;
            if (dv == 10) {
                dv = 0;
            }
            if (dv != c.charAt(t) - '0') {
                return false;
            }
        }
        return true;
    }
}
