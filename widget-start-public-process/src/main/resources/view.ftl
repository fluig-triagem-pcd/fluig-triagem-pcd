<div id="PcdTriagem_${instanceId}" class="wcm-widget-class super-widget fluig-style-guide pcd-triagem"
     data-params="PcdTriagem.instance()">
  <form role="form" onsubmit="return false;" autocomplete="off">
    <h2>Triagem de Pessoa com Deficiência (PCD)</h2>
    <p class="pcd-aviso">Saúde Ocupacional. Seus dados são sigilosos e serão vistos apenas pela equipe médica.</p>

    <div class="form-group">
      <label>1. Nome completo *</label>
      <input type="text" class="form-control" data-pcd="nomeCompleto" maxlength="150">
    </div>
    <div class="form-group">
      <label>2. Função</label>
      <input type="text" class="form-control" data-pcd="funcao" maxlength="100">
    </div>
    <div class="form-group">
      <label>3. CPF *</label>
      <input type="text" class="form-control" data-pcd="cpf" maxlength="14" placeholder="000.000.000-00">
    </div>
    <div class="form-group">
      <label>4. Número de WhatsApp com DDD *</label>
      <input type="text" class="form-control" data-pcd="whatsapp" maxlength="20" placeholder="(71) 90000-0000">
    </div>
    <div class="form-group">
      <label>5. Qual a sua deficiência? *</label>
      <select class="form-control" data-pcd="tipoDeficiencia">
        <option value="">Selecione</option>
        <option>Física</option><option>Auditiva</option><option>Visual</option>
        <option>Mental</option><option>Múltipla</option>
      </select>
    </div>
    <div class="form-group">
      <label>6. Qual a origem da sua deficiência? *</label>
      <select class="form-control" data-pcd="origemDeficiencia">
        <option value="">Selecione</option>
        <option>Congênita</option><option>Doença</option><option>Pós-operatório</option>
        <option>Acidente comum</option><option>Acidente de trabalho</option>
      </select>
    </div>
    <div class="form-group">
      <label>7. Como pessoa com deficiência, quais atividades tem dificuldade em realizar no dia a dia?</label>
      <textarea class="form-control" rows="3" data-pcd="dificuldades" maxlength="2000"></textarea>
    </div>
    <div class="form-group">
      <label>8. Possui alguma queixa de saúde no momento?</label>
      <textarea class="form-control" rows="3" data-pcd="queixaSaude" maxlength="2000"></textarea>
    </div>

    <div class="form-group pcd-videos">
      <label>9. Vídeos *</label>
      <p class="pcd-ajuda">Envie de 1 a 2 vídeos curtos, de no máximo 30 segundos cada. Formatos: MP4, MOV ou WEBM, até 100 MB cada. Os vídeos serão vistos apenas pela equipe médica.</p>

      <label class="pcd-sub">Vídeo 1 (obrigatório)</label>
      <input type="file" class="form-control" data-pcd-video="1"
             accept="video/mp4,video/quicktime,video/webm,.mp4,.mov,.webm">

      <label class="pcd-sub">Vídeo 2 (opcional)</label>
      <input type="file" class="form-control" data-pcd-video="2"
             accept="video/mp4,video/quicktime,video/webm,.mp4,.mov,.webm">

      <div class="pcd-progresso" data-pcd-progresso style="display:none;">
        <div class="pcd-progresso-barra" data-pcd-barra></div>
      </div>
    </div>

    <!-- campo isca anti-robô: deve ficar vazio -->
    <div class="pcd-isca" aria-hidden="true">
      <input type="text" data-pcd="website" tabindex="-1" autocomplete="off">
    </div>

    <div class="form-group">
      <label>10. Declara ter ciência que o atendimento à distância é limitado por não permitir a realização do exame físico completo, que, mesmo após a consulta à distância, poderá ser necessária a presença no consultório para uma consulta presencial e autoriza o registro dessa consulta pelo Dr. Fabio Murillo de Oliveira, inscrito no CRM-BA sob o nº 15.797, tendo ciência que as informações serão guardadas em prontuário médico cujo sigilo e confidencialidade repousam nas regras consagradas do Código de Ética Médica, Resolução nº 2217/18 do Conselho Federal de Medicina? *</label>
      <div class="radio"><label><input type="radio" name="pcdCiencia_${instanceId}" value="Sim" data-pcd-ciencia> Sim</label></div>
      <div class="radio"><label><input type="radio" name="pcdCiencia_${instanceId}" value="Não" data-pcd-ciencia> Não</label></div>
    </div>

    <button type="button" class="btn btn-primary" data-pcd-enviar>Enviar</button>
    <div class="pcd-msg" data-pcd-msg></div>
  </form>
</div>
