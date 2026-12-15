(function () {
  'use strict';

  function mount(group,modelRow,selectRow,node,api) {
    var host=node('div','','translationProfiles');
    group.insertBefore(host,modelRow);
    var select=selectRow(host,'当前服务',[],'',function(id){closeEditor();api.choose(id);refresh();});
    var hint=node('p','','translationEndpoint',host);
    var controls=node('div','','translationControls',host);
    var create=button(controls,'新建配置',function(){openEditor(null);});
    var edit=button(controls,'编辑',function(){openEditor(current());});
    var remove=button(controls,'删除',deleteProfile);
    var reload=button(controls,'重新读取配置',api.reload);
    var notice=node('p','','translationStatus',host);
    notice.setAttribute('role','status');
    var draft=node('div','','translationDraft',host);
    draft.hidden=true;
    var saving=false;

    function button(parent,text,action,primary) {
      var value=node('button',text,primary?'primary':'quiet',parent);
      value.type='button';
      value.onclick=action;
      return value;
    }
    function current() {
      return api.getProfiles().find(function(value){return value.id===api.getSelected();});
    }
    function option(value,label) {
      var item=node('option',label,'',select);
      item.value=value;
      return item;
    }
    function refresh() {
      var profile=current(), selected=api.getSelected(), state=api.status();
      select.textContent='';
      option('','B 站 Index（内置）');
      api.getProfiles().forEach(function(value){option(value.id,value.name+'（自定义）');});
      if (selected && !profile) option(selected,'所选配置暂不可用').disabled=true;
      select.value=selected;
      select.disabled=state==='loading' || saving;
      modelRow.hidden=!!selected;
      create.disabled=state!=='ready' || saving;
      edit.hidden=remove.hidden=!profile;
      edit.disabled=remove.disabled=saving;
      reload.hidden=state!=='error';
      if (state==='error') hint.textContent='无法读取自定义配置。';
      else if (state==='loading') hint.textContent='正在读取自定义配置…';
      else if (profile) hint.textContent=profile.address+(profile.cleartext?' · 局域网 HTTP 明文传输':'');
      else hint.textContent='';
    }
    function closeEditor() {
      draft.textContent='';
      draft.hidden=true;
    }
    function field(parent,label,type,placeholder,value,max) {
      var row=node('label','','translationField',parent);
      node('span',label,'',row);
      var input=node(type==='textarea'?'textarea':'input','','stationInput',row);
      if (type!=='textarea') input.type=type;
      else input.rows=3;
      input.placeholder=placeholder;
      input.value=value;
      input.maxLength=max;
      input.autocomplete='off';
      input.spellcheck=false;
      input.setAttribute('autocapitalize','none');
      return input;
    }
    function checkbox(parent,label) {
      var row=node('label','','settingRow',parent);
      node('span',label,'',row);
      var check=node('input','','',row);
      check.type='checkbox';
      return check;
    }

    function openEditor(profile) {
      if (saving) return;
      closeEditor();
      notice.textContent='';
      draft.hidden=false;
      node('h3',profile?'编辑配置':'新建 OpenAI 兼容配置','',draft);
      var name=field(draft,'配置名称','text','例如 我的翻译',profile?profile.name:'',40);
      var address=field(draft,'服务地址','url','https://服务地址/v1',profile?profile.address:'',2048);
      var model=field(draft,'模型 ID','text','服务商提供的模型 ID',profile?profile.model:'',256);
      var key=field(draft,'API Key（可选）','password',profile&&profile.hasKey?'已保存 · 留空则保留':'可留空','',8192);
      var clearKey=profile&&profile.hasKey ? checkbox(draft,'清除已保存的 API Key') : null;
      var advanced=node('details','','translationAdvanced',draft);
      node('summary','高级请求设置','',advanced);
      var headers=field(advanced,'自定义请求头（可选）','textarea',
        profile&&profile.hasHeaders?'已保存 · 留空则保留':'例如 X-Api-Key: 值','',168000);
      node('p','每行填写一个「名称: 值」。填写新请求头会替换已保存的整组请求头。','',advanced);
      var clearHeaders=profile&&profile.hasHeaders ? checkbox(advanced,'清除已保存的请求头') : null;
      node('p','API Key 和请求头加密保存在本机。修改请求地址时，请重新填写新地址需要的凭据。局域网 HTTP 会明文传输。','',draft);
      var status=node('p','','translationStatus',draft);
      status.setAttribute('role','status');
      var actions=node('div','','translationControls',draft);
      var save=button(actions,'保存并使用',function(){submit('save');},true);
      var test=button(actions,'测试连接',function(){submit('test');});
      var back=button(actions,'取消',closeEditor);
      name.focus();

      function submit(action) {
        var values={id:profile?profile.id:'',name:name.value,address:address.value,model:model.value,key:key.value,
          headers:headers.value,clearKey:!!(clearKey&&clearKey.checked),
          clearHeaders:!!(clearHeaders&&clearHeaders.checked)};
        saving=true;
        refresh();
        Array.prototype.forEach.call(draft.querySelectorAll('input,textarea'),function(input){input.disabled=true;});
        save.disabled=test.disabled=back.disabled=true;
        status.textContent=action==='test'?'正在翻译测试句…':'正在加密保存…';
        api.submit(action,values).then(function(result) {
          if (action==='save') {
            closeEditor();notice.textContent='已保存并切换翻译服务。';
          } else {
            status.textContent='连接成功 · '+result.translation;
          }
        },function(error){status.textContent=error.message || '翻译服务暂不可用。';}).then(function(){
          saving=false;
          refresh();
          Array.prototype.forEach.call(draft.querySelectorAll('input,textarea'),function(input){input.disabled=false;});
          save.disabled=test.disabled=back.disabled=false;
        });
      }
    }
    function deleteProfile() {
      var profile=current();
      if (!profile || saving || !window.confirm('删除翻译配置「'+profile.name+'」？')) return;
      saving=true;
      closeEditor();
      refresh();
      api.submit('delete',{id:profile.id}).then(function(){
        notice.textContent='已删除配置，当前使用内置翻译。';
      },function(error){notice.textContent=error.message;}).then(function(){saving=false;refresh();});
    }
    return refresh;
  }
  window.ReplayTranslationSettings={mount:mount};
}());
