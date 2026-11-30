var PcdTriagem = SuperWidget.extend({
    enviando: false,
    refs: { 1: null, 2: null },   // referencias dos videos ja enviados
    MAX_VIDEO_MB: 100,
    MAX_SEGUNDOS: 30,

    init: function () {
        var that = this;
        var $raiz = this.DOM;
        $raiz.find('[data-pcd-enviar]').on('click', function () { that.enviar(); });
        $raiz.find('[data-pcd-video]').on('change', function () { that.aoEscolherVideo(this); });
    },

    campo: function (nome) {
        return $.trim(this.DOM.find('[data-pcd="' + nome + '"]').val() || '');
    },

    mensagem: function (texto, ok) {
        this.DOM.find('[data-pcd-msg]').text(texto).removeClass('ok erro').addClass(ok ? 'ok' : 'erro');
    },

    /** pct < 0 esconde a barra */
    progresso: function (pct) {
        var $p = this.DOM.find('[data-pcd-progresso]');
        if (pct < 0) { $p.hide(); return; }
        $p.show();
        this.DOM.find('[data-pcd-barra]').css('width', pct + '%');
    },

    extensao: function (arquivo) {
        var m = /\.([A-Za-z0-9]+)$/.exec(arquivo.name || '');
        return m ? m[1].toLowerCase() : '';
    },

    erroDe: function (xhr, padrao) {
        var msg = padrao;
        try { msg = JSON.parse(xhr.responseText).mensagem || padrao; } catch (e) {}
        return msg;
    },

    /** Le a duracao do video no proprio navegador. Se nao conseguir ler, devolve null. */
    lerDuracao: function (arquivo, cb) {
        var url = null, feito = false;
        var v = document.createElement('video');
        var fim = function (d) {
            if (feito) { return; }
            feito = true;
            try { if (url) { URL.revokeObjectURL(url); } } catch (e) {}
            cb(d);
        };
        try {
            url = URL.createObjectURL(arquivo);
            v.preload = 'metadata';
            v.onloadedmetadata = function () { fim(isFinite(v.duration) ? v.duration : null); };
            v.onerror = function () { fim(null); };
            setTimeout(function () { fim(null); }, 5000);
            v.src = url;
        } catch (e) { fim(null); }
    },

    /** Ao escolher o arquivo: confere formato, tamanho e duracao. */
    aoEscolherVideo: function (input) {
        var that = this;
        var n = parseInt($(input).attr('data-pcd-video'), 10);
        this.refs[n] = null;           // trocou o arquivo: o envio anterior deixa de valer
        this.progresso(-1);
        var arquivo = input.files && input.files.length ? input.files[0] : null;
        if (!arquivo) { return; }

        var recusar = function (msg) { $(input).val(''); that.mensagem(msg, false); };

        if (['mp4', 'mov', 'webm'].indexOf(this.extensao(arquivo)) < 0) {
            return recusar('Formato de vídeo não aceito. Use MP4, MOV ou WEBM.');
        }
        if (arquivo.size > this.MAX_VIDEO_MB * 1024 * 1024) {
            return recusar('O vídeo ' + n + ' é maior que ' + this.MAX_VIDEO_MB + ' MB. Grave um vídeo mais curto ou em qualidade menor.');
        }
        this.mensagem('', true);
        this.lerDuracao(arquivo, function (d) {
            // 1 segundo de tolerancia; se o navegador nao leu a duracao, segue
            if (d !== null && d > that.MAX_SEGUNDOS + 1) {
                recusar('O vídeo ' + n + ' tem mais de ' + that.MAX_SEGUNDOS + ' segundos. Envie um vídeo de no máximo ' + that.MAX_SEGUNDOS + ' segundos.');
            }
        });
    },

    arquivoDe: function (n) {
        var input = this.DOM.find('[data-pcd-video="' + n + '"]').get(0);
        return input && input.files && input.files.length ? input.files[0] : null;
    },

    enviarVideo: function (arquivo, ext, rotulo, aoTerminar, aoFalhar) {
        var that = this;
        $.ajax({
            url: WCMAPI.serverURL + '/start-public-process-api/api/v1/pcd/video?ext=' + encodeURIComponent(ext),
            type: 'POST',
            contentType: 'application/octet-stream',
            data: arquivo,
            processData: false,
            dataType: 'json',
            xhr: function () {
                var xhr = $.ajaxSettings.xhr();
                if (xhr.upload) {
                    xhr.upload.addEventListener('progress', function (e) {
                        if (e.lengthComputable) {
                            var pct = Math.round(e.loaded * 100 / e.total);
                            that.progresso(pct);
                            that.mensagem('Enviando ' + rotulo + '... ' + pct + '%', true);
                        }
                    }, false);
                }
                return xhr;
            }
        }).done(function (r) {
            if (r && r.ok && r.videoRef) { aoTerminar(r.videoRef); }
            else { aoFalhar((r && r.mensagem) || 'Não foi possível enviar o vídeo.'); }
        }).fail(function (xhr) {
            aoFalhar(that.erroDe(xhr, 'Não foi possível enviar o vídeo. Tente novamente.'));
        });
    },

    enviarDados: function (dados) {
        var that = this;
        this.mensagem('Enviando dados...', true);
        $.ajax({
            url: WCMAPI.serverURL + '/start-public-process-api/api/v1/pcd/enviar',
            type: 'POST',
            contentType: 'application/json; charset=UTF-8',
            data: JSON.stringify(dados),
            dataType: 'json'
        }).done(function (r) {
            that.mensagem((r && r.mensagem ? r.mensagem : 'Enviado com sucesso.') +
                          (r && r.protocolo ? ' Protocolo: ' + r.protocolo : ''), true);
            that.DOM.find('input[type=text], input[type=file], textarea').val('');
            that.DOM.find('select').val('');
            that.DOM.find('[data-pcd-ciencia]').prop('checked', false);
            that.refs = { 1: null, 2: null };
            that.progresso(-1);
        }).fail(function (xhr) {
            that.mensagem(that.erroDe(xhr, 'Não foi possível enviar agora. Tente novamente mais tarde.'), false);
        }).always(function () {
            that.enviando = false;
        });
    },

    enviar: function () {
        var that = this;
        if (this.enviando) { return; }

        var ciencia = this.DOM.find('[data-pcd-ciencia]:checked').val() || '';
        var dados = {
            nomeCompleto: this.campo('nomeCompleto'),
            funcao: this.campo('funcao'),
            cpf: this.campo('cpf'),
            whatsapp: this.campo('whatsapp'),
            tipoDeficiencia: this.campo('tipoDeficiencia'),
            origemDeficiencia: this.campo('origemDeficiencia'),
            dificuldades: this.campo('dificuldades'),
            queixaSaude: this.campo('queixaSaude'),
            website: this.campo('website'),
            ciencia: ciencia === 'Sim' ? 'Sim' : 'Não'
        };

        var arq1 = this.arquivoDe(1);
        var arq2 = this.arquivoDe(2);

        if (dados.nomeCompleto.length < 3) { return this.mensagem('Informe o nome completo (item 1).', false); }
        if (dados.cpf.replace(/\D/g, '').length !== 11) { return this.mensagem('Informe um CPF válido (item 3).', false); }
        if (dados.whatsapp.replace(/\D/g, '').length < 10) { return this.mensagem('Informe o WhatsApp com DDD (item 4).', false); }
        if (!dados.tipoDeficiencia) { return this.mensagem('Selecione a sua deficiência (item 5).', false); }
        if (!dados.origemDeficiencia) { return this.mensagem('Selecione a origem da sua deficiência (item 6).', false); }
        if (!arq1) { return this.mensagem('Anexe o vídeo 1 (item 9, obrigatório).', false); }
        if (ciencia === '') { return this.mensagem('Responda o item 10.', false); }
        if (ciencia !== 'Sim') { return this.mensagem('Para prosseguir é necessário declarar ciência (item 10: Sim).', false); }

        this.enviando = true;

        // sequencia: video 1 -> video 2 (se houver) -> dados
        var passoDados = function () {
            dados.videoRef = that.refs[1];
            if (arq2) { dados.videoRef2 = that.refs[2]; }
            that.progresso(100);
            that.enviarDados(dados);
        };
        var falhou = function (msg) {
            that.enviando = false;
            that.progresso(-1);
            that.mensagem(msg, false);
        };
        var passoVideo2 = function () {
            if (!arq2) { return passoDados(); }
            if (that.refs[2]) { return passoDados(); }
            that.progresso(0);
            that.enviarVideo(arq2, that.extensao(arq2), 'vídeo 2', function (ref) {
                that.refs[2] = ref;
                passoDados();
            }, falhou);
        };

        if (this.refs[1]) { return passoVideo2(); }   // video 1 ja enviado numa tentativa anterior
        this.progresso(0);
        this.mensagem('Enviando vídeo 1... 0%', true);
        this.enviarVideo(arq1, this.extensao(arq1), 'vídeo 1', function (ref) {
            that.refs[1] = ref;
            passoVideo2();
        }, falhou);
    }
});
