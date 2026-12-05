// J.A.R.V.I.S pessoal — lógica da tela (voz, comandos, Supabase, celular).
import { Capacitor, registerPlugin } from '@capacitor/core';

const $ = s => document.querySelector(s);
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const JV = window.JV = { state: 'espera', level: 0, target: 0, leve: matchMedia('(prefers-reduced-motion: reduce)').matches, freq: null, an: null };
const NATIVO = Capacitor.isNativePlatform();
const Geo = registerPlugin('Geolocation');
const Reconhecer = registerPlugin('SpeechRecognition');
const Cel = registerPlugin('JarvisNative');

/* ---------------- estado e utilidades ---------------- */
const LABEL = { espera: 'EM ESPERA', escutando: 'ESCUTANDO', processando: 'PROCESSANDO', respondendo: 'RESPONDENDO' };
function setState(s) { JV.state = s; document.body.dataset.state = s; $('#estadoTxt').textContent = LABEL[s]; }
function acende(id) { const c = $(id); if (!c) return; c.classList.add('acende'); setTimeout(() => c.classList.remove('acende'), 1400); }
function toast(t) { const e = $('#toast'); e.textContent = t; e.classList.add('on'); clearTimeout(e._t); e._t = setTimeout(() => e.classList.remove('on'), 4000); }
const pt = s => /[.!?…]$/.test(s) ? s : s + '.';
const ls = { get: k => { try { return localStorage.getItem(k); } catch (e) { return null; } }, set: (k, v) => { try { v == null ? localStorage.removeItem(k) : localStorage.setItem(k, v); } catch (e) { } } };
const svg = p => `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">${p}</svg>`;
const ICON = { ok: '<path d="M5 12l5 5 9-10"/>', or: '<path d="M12 7v6M12 17h.01"/><circle cx="12" cy="12" r="9"/>', cy: '<circle cx="12" cy="12" r="9"/><path d="M12 8v5M12 16h.01"/>' };

/* ---------------- abas (celular) ---------------- */
function irPara(aba) {
  document.querySelectorAll('.abas button').forEach(b => b.setAttribute('aria-selected', String(b.dataset.ir === aba)));
  document.querySelectorAll('[data-tab]').forEach(s => s.classList.toggle('ativo', s.dataset.tab === aba));
  if (aba === 'lugares') { carregarLugares(); posicao().catch(() => { }); }
}
document.querySelector('.abas').addEventListener('click', e => { const b = e.target.closest('button[data-ir]'); if (b) irPara(b.dataset.ir); });
irPara('hoje');

/* ---------------- relógio ---------------- */
function relogio() { const d = new Date(); $('#hora').textContent = d.toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' }); const s = d.toLocaleDateString('pt-BR', innerWidth < 600 ? { weekday: 'short', day: '2-digit', month: 'short' } : { weekday: 'long', day: '2-digit', month: 'long' }).replace(/\./g, ''); $('#data').textContent = s.charAt(0).toUpperCase() + s.slice(1); }
relogio(); setInterval(relogio, 15000);

/* ---------------- dados ---------------- */
const D = { meta: null, metaCfg: { dia_util: 2, fim_de_semana: 4 }, feitosHoje: 0, semana: [0, 0, 0, 0, 0, 0, 0], temasTotal: 0, temasDisp: 0, proximoTema: '', fila: [], avisos: [], lugares: [] };
const ST = { sb: false, erro: '', ultimo: '', voz: '', pos: null };
const META = d => [0, 6].includes(d.getDay()) ? D.metaCfg.fim_de_semana : D.metaCfg.dia_util;
const DIAS = ['Seg', 'Ter', 'Qua', 'Qui', 'Sex', 'Sáb', 'Dom'];
const TIPO = { ok: 'ok', atencao: 'or', info: 'cy' };

function render() {
  const hoje = new Date(), meta = D.meta ?? META(hoje), f = D.feitosHoje;
  $('#metaTxt').textContent = 'meta ' + meta;
  $('#feitos').textContent = f + '/' + meta;
  const c = 2 * Math.PI * 50; $('#arco').setAttribute('stroke-dasharray', (c * Math.min(1, f / meta)) + ' ' + c);
  $('#placarFrase').innerHTML = !ST.sb ? 'Conecte ao Supabase para ver o placar real.' : f >= meta ? '<strong>Meta batida.</strong> Tudo o que vier agora é bônus.' : `Faltam <strong>${meta - f} ${meta - f === 1 ? 'vídeo' : 'vídeos'}</strong> para a meta de hoje.`;
  const di = (hoje.getDay() + 6) % 7;
  $('#semana').innerHTML = DIAS.map((n, i) => { const m = i >= 5 ? D.metaCfg.fim_de_semana : D.metaCfg.dia_util, v = D.semana[i] || 0; return `<div class="dia${i === di ? ' hoje' : ''}"><div class="b"><i style="height:${Math.min(100, v / m * 100)}%"></i></div>${n}</div>`; }).join('');
  $('#nAvisos').textContent = D.avisos.length || '';
  $('#avisos').innerHTML = D.avisos.length ? D.avisos.map(a => `<li class="clic" data-id="${a.id}" title="Toque para marcar como visto"><span class="ic ${a.tipo === 'cy' ? '' : a.tipo}">${svg(ICON[a.tipo])}</span><span class="t">${esc(a.t)}<small>${esc(a.d)}</small></span><time>${esc(a.h)}</time></li>`).join('') : '<li><span class="vazio">Nenhum aviso novo.</span></li>';
  $('#nFila').textContent = D.fila.length ? D.fila.length + ' itens' : '';
  const E = { pronto: ['pronto', 'Pronto'], rascunho: ['and', 'Rascunho'], postado: ['pronto', 'Postado'] };
  $('#fila').innerHTML = D.fila.length ? D.fila.map(v => `<li><span class="ic ok">${svg('<path d="M7 5l11 7-11 7z"/>')}</span><span class="t">${v.link ? `<a href="${esc(v.link)}" target="_blank" rel="noopener">${esc(v.t)}</a>` : esc(v.t)}</span><span class="etq ${E[v.e]?.[0] || ''}">${E[v.e]?.[1] || esc(v.e)}</span></li>`).join('') : '<li><span class="vazio">Nenhum vídeo registrado ainda.</span></li>';
  $('#proxTema').textContent = D.proximoTema || (ST.sb ? 'Banco vazio: peça ao Claude para sincronizar os temas' : '—');
  $('#barTemas').style.width = (D.temasTotal ? D.temasDisp / D.temasTotal * 100 : 0) + '%';
  $('#temasDisp').textContent = D.temasDisp + ' disponíveis'; $('#temasTot').textContent = D.temasTotal + ' no banco';
  $('#lugares').innerHTML = D.lugares.length ? D.lugares.map(l => `<li><span class="ic">${svg('<path d="M12 21s-7-6.2-7-11a7 7 0 0 1 14 0c0 4.8-7 11-7 11z"/>')}</span><span class="t">${esc(l.nome)}<small>${ST.pos ? fmtDist(haversine(ST.pos.lat, ST.pos.lng, l.lat, l.lng)) + ' em linha reta' : ''}</small></span><button class="btn" data-rota="${esc(l.nome)}" type="button">Quanto falta?</button></li>`).join('') : '<li><span class="vazio">Nenhum lugar salvo. Diga "salvar aqui como casa" ou use o campo abaixo.</span></li>';
  const con = [
    ['Supabase', ST.sb, ST.sb ? 'conectado' : (ST.erro || 'não conectado')],
    ['Claude (conector)', !!ST.ultimo, ST.ultimo ? 'último registro ' + ST.ultimo : 'sem registros'],
    ['Voz Jarvis BR', ST.voz === true, ST.voz === true ? 'ativa' : (ST.voz || 'aguardando 1ª fala')],
    ['Localização', !!ST.pos, ST.pos ? 'ativa' : 'desligada'],
    ['App do celular', NATIVO, NATIVO ? 'volume e música ok' : 'versão web'],
    ...(NATIVO ? [['Instagram (downloads)', !!ST.insta, ST.insta ? 'conta secundária conectada' : 'diga "conectar Instagram"']] : [])
  ];
  $('#con').innerHTML = con.map(([n, ok, t]) => `<li><span class="luz${ok ? ' ok' : ''}"></span><span class="t">${esc(n)}</span><span class="etq">${esc(t)}</span></li>`).join('');
}

/* ---------------- Supabase ---------------- */
const SB_URL = 'https://moveasrxlsmmxiseccpb.supabase.co', SB_KEY = 'sb_publishable_pHdNvn1SQFW5IT9C7yTlYg_RPObw_Bv';
let TOKEN = ls.get('jv_token'), vistos = null, timer = null;

/* ---------------- login do dono (Supabase Auth: e-mail + senha) ----------------
   Além do token, o Supabase só atende quem está logado com o e-mail do dono.
   No Android a sessão fica só no app nativo (que também a renova); no navegador, no localStorage. */
let SESSAO = null; try { SESSAO = NATIVO ? null : JSON.parse(ls.get('jv_sessao') || 'null'); } catch (e) { }
let renovando = null;
async function auth(caminho, corpo, acessoTok) {
  const h = { apikey: SB_KEY, 'Content-Type': 'application/json' };
  if (acessoTok) h.Authorization = 'Bearer ' + acessoTok;
  const r = await fetch(SB_URL + '/auth/v1/' + caminho, { method: 'POST', headers: h, body: JSON.stringify(corpo || {}) });
  const d = await r.json().catch(() => ({}));
  if (!r.ok) { const e = new Error(erroLogin(d, r.status)); e.status = r.status; throw e; }
  return d;
}
function erroLogin(d, st) {
  const m = `${d.error_code || d.code || ''} ${d.msg || d.message || d.error_description || ''}`;
  if (st === 429 || /rate|too many|over_/i.test(m)) return 'Muitas tentativas. Espere alguns minutos.';
  if (/invalid_credentials|invalid login/i.test(m)) return 'E-mail ou senha incorretos.';
  if (/not_confirmed|not confirmed/i.test(m)) return 'Confirme o e-mail primeiro (veja a caixa de entrada).';
  if (/weak_password|password should/i.test(m)) return 'Senha fraca: use pelo menos 10 caracteres, com letras e números.';
  if (/already|exists/i.test(m)) return 'Esse e-mail já tem conta. Use Entrar.';
  if (/signup_disabled|signups not allowed/i.test(m)) return 'A criação de contas está desligada.';
  return 'Não consegui entrar agora.';
}
async function guardarSessao(d) {
  const s = d ? { a: d.access_token, r: d.refresh_token, exp: d.expires_at || Math.floor(Date.now() / 1000) + (d.expires_in || 3600) } : null;
  if (NATIVO) { await Cel.sessao(s ? { gravar: s, url: SB_URL, chave: SB_KEY } : { limpar: true }); return; }
  SESSAO = s; ls.set('jv_sessao', s ? JSON.stringify(s) : null);
}
/** Token de acesso do login (renova sozinho). null = precisa entrar de novo. */
async function acesso() {
  if (NATIVO) { try { return (await Cel.sessao({})).acesso || null; } catch (e) { return null; } }
  if (!SESSAO) return null;
  if (SESSAO.exp - 60 > Date.now() / 1000) return SESSAO.a;
  if (!renovando) renovando = auth('token?grant_type=refresh_token', { refresh_token: SESSAO.r })
    .then(async d => { await guardarSessao(d); return SESSAO.a; })
    .catch(async e => { if (e.status >= 400 && e.status < 500 && e.status !== 429) await guardarSessao(null); return null; })
    .finally(() => { renovando = null; });
  return renovando;
}
async function cabecalhos() {
  const h = { apikey: SB_KEY, 'Content-Type': 'application/json' }, a = await acesso();
  if (a) h.Authorization = 'Bearer ' + a;
  return h;
}
let avisouLogin = false;
function pedirLogin(msg) {
  ST.sb = false; ST.erro = 'login'; render();
  if (!avisouLogin) { avisouLogin = true; abrirAcesso(msg || 'Entre com seu e-mail e a senha do Jarvis.'); }
}
async function rpc(fn, args) {
  const r = await fetch(SB_URL + '/rest/v1/rpc/' + fn, { method: 'POST', headers: await cabecalhos(), body: JSON.stringify(args) });
  if (!r.ok) {
    let m = ''; try { m = (await r.json()).message || ''; } catch (e) { }
    if (r.status === 401 || /permission denied|JWT/i.test(m)) throw new Error('login');
    throw new Error(/token/.test(m) ? 'token inválido' : (m || 'erro ' + r.status));
  }
  const t = await r.text(); return t ? JSON.parse(t) : null;
}
async function funcao(nome, corpo) {
  const r = await fetch(SB_URL + '/functions/v1/' + nome, { method: 'POST', headers: await cabecalhos(), body: JSON.stringify({ token: TOKEN, ...corpo }) });
  if (r.status === 401) pedirLogin();
  return r;
}
const hm = iso => new Date(iso).toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' });
async function carregar() {
  if (!TOKEN) { render(); return; }
  try {
    const d = await rpc('jarvis_painel', { p_token: TOKEN });
    Object.assign(D, {
      meta: d.meta, metaCfg: d.meta_cfg, feitosHoje: d.feitos_hoje, semana: d.semana, temasTotal: d.temas.total, temasDisp: d.temas.disponiveis, proximoTema: d.temas.proximo || '',
      fila: d.fila.map(v => ({ t: v.titulo, e: v.status, link: v.link })),
      avisos: d.avisos.map(a => ({ id: a.id, tipo: TIPO[a.tipo] || 'cy', t: a.titulo, d: a.detalhe || '', h: hm(a.criado_em) }))
    });
    ST.sb = true; ST.erro = ''; ST.ultimo = d.fila[0] ? new Date(d.fila[0].dia + 'T12:00').toLocaleDateString('pt-BR', { day: '2-digit', month: '2-digit' }) : '';
    const m = $('#modo'); m.classList.add('on'); m.querySelector('span').textContent = 'Conectado';
    const novos = d.avisos.filter(a => vistos && !vistos.has(a.id)); vistos = new Set(d.avisos.map(a => a.id));
    render();
    if (novos.length) { acende('#cAvisos'); if (JV.state === 'espera') { const a = novos[0]; falar(a.titulo === 'Vídeo pronto' ? `Vídeo pronto, senhor: ${pt(a.detalhe)}` : pt(a.titulo) + (a.detalhe ? ' ' + pt(a.detalhe) : '')); } }
  } catch (e) {
    if (e.message === 'login') return pedirLogin();
    ST.sb = false; ST.erro = e.message === 'token inválido' ? 'token ou login inválido' : 'sem acesso'; render();
    if (e.message === 'token inválido' && !avisouLogin) { avisouLogin = true; abrirAcesso('Token ou login inválido. Confira o token e entre de novo.'); }
  }
}
async function carregarLugares() { if (!TOKEN) return; try { D.lugares = await rpc('jarvis_lugares', { p_token: TOKEN }) || []; render(); } catch (e) { } }
function iniciar() { clearInterval(timer); render(); if (TOKEN) { carregar(); carregarLugares(); timer = setInterval(carregar, 15000); } }
/* Tela de acesso: token + e-mail + senha. Depois de 5 senhas erradas, trava 5 minutos neste aparelho
   (o Supabase também limita as tentativas por rede, do lado do servidor). */
function abrirAcesso(msg) {
  $('#tok').value = ''; $('#senha').value = '';
  $('#tok').placeholder = TOKEN ? 'token do painel (já salvo; deixe vazio)' : 'token do painel';
  $('#conInfo').textContent = msg || 'O token fica salvo só neste aparelho. O login é o seu e-mail e a senha do Jarvis.';
  $('#veu').classList.add('on'); (TOKEN ? $('#email') : $('#tok')).focus();
}
const travadoAte = () => +(ls.get('jv_trava') || 0);
function errouSenha() {
  const n = +(ls.get('jv_erros') || 0) + 1;
  if (n >= 5) { ls.set('jv_trava', String(Date.now() + 5 * 60000)); ls.set('jv_erros', null); return 'Senha errada 5 vezes. Tente de novo em 5 minutos.'; }
  ls.set('jv_erros', String(n)); return `E-mail ou senha incorretos. Restam ${5 - n} tentativas.`;
}
async function acessar(criar) {
  if (Date.now() < travadoAte()) return toast(`Acesso travado. Tente em ${Math.ceil((travadoAte() - Date.now()) / 60000)} min.`);
  const t = $('#tok').value.trim() || TOKEN, email = $('#email').value.trim(), senha = $('#senha').value;
  if (!t) return toast('Cole o token do painel.');
  if (!email || !senha) return toast('Digite o e-mail e a senha.');
  if (criar && (senha.length < 10 || !/[a-z]/i.test(senha) || !/\d/.test(senha))) return toast('Senha fraca: pelo menos 10 caracteres, com letras e números.');
  const bt = $('#fCon').querySelectorAll('button'); bt.forEach(b => b.disabled = true);
  try {
    if (criar) {
      const d = await auth('signup', { email, password: senha });
      if (!d.access_token) { $('#conInfo').textContent = 'Conta criada. Abra o e-mail de confirmação, toque no link e depois volte aqui e toque em Entrar.'; return; }
      await guardarSessao(d);
    } else {
      await guardarSessao(await auth('token?grant_type=password', { email, password: senha }));
    }
    ls.set('jv_erros', null);
    TOKEN = t; ls.set('jv_token', t); vistos = null; avisouLogin = false;
    $('#senha').value = ''; $('#veu').classList.remove('on'); iniciar(); toast('Acesso liberado.');
  } catch (e) {
    toast(e.status === 400 && /incorretos/.test(e.message) ? errouSenha() : e.message);
  } finally { bt.forEach(b => b.disabled = false); }
}
$('#modo').addEventListener('click', () => abrirAcesso());
$('#fecharCon').addEventListener('click', () => $('#veu').classList.remove('on'));
$('#fCon').addEventListener('submit', e => { e.preventDefault(); acessar(false); });
$('#criarConta').addEventListener('click', () => acessar(true));
$('#sairCon').addEventListener('click', async () => {
  const a = await acesso(); if (a) await auth('logout?scope=local', {}, a).catch(() => { });
  await guardarSessao(null).catch(() => { }); ls.set('jv_token', null); location.reload();
});
$('#sairTodos').addEventListener('click', async () => {
  const a = await acesso();
  if (a) { try { await auth('logout?scope=global', {}, a); } catch (e) { return toast('Não consegui encerrar as outras sessões agora.'); } }
  await guardarSessao(null).catch(() => { }); toast('Saí de todos os aparelhos.'); setTimeout(() => location.reload(), 1200);
});
$('#avisos').addEventListener('click', async e => { const li = e.target.closest('li[data-id]'); if (!li || !TOKEN) return; try { await rpc('jarvis_aviso_lido', { p_token: TOKEN, p_id: +li.dataset.id }); li.remove(); carregar(); } catch (err) { toast('Não consegui marcar o aviso.'); } });

/* ---------------- localização ---------------- */
let ultimaFix = null, vigia = null;
function haversine(a, b, c, d) { const R = 6371000, r = Math.PI / 180, x = Math.sin((c - a) * r / 2) ** 2 + Math.cos(a * r) * Math.cos(c * r) * Math.sin((d - b) * r / 2) ** 2; return 2 * R * Math.asin(Math.sqrt(x)); }
function fmtDist(m) { if (m < 950) return Math.max(10, Math.round(m / 10) * 10) + ' metros'; const k = m / 1000; return (k >= 10 ? Math.round(k) : k.toFixed(1).replace('.', ',').replace(',0', '')) + ' quilômetros'; }
function fmtTempo(s) { const min = Math.max(1, Math.round(s / 60)); if (min < 60) return min + (min === 1 ? ' minuto' : ' minutos'); const h = Math.floor(min / 60), r = min % 60; return h + (h === 1 ? ' hora' : ' horas') + (r ? ' e ' + r + ' minutos' : ''); }
function registrarFix(c) {
  const agora = { lat: c.latitude, lng: c.longitude, speed: (typeof c.speed === 'number' && c.speed >= 0) ? c.speed : null, t: Date.now() };
  if (agora.speed == null && ultimaFix) { const dt = (agora.t - ultimaFix.t) / 1000; if (dt > 1 && dt < 30) agora.speed = haversine(ultimaFix.lat, ultimaFix.lng, agora.lat, agora.lng) / dt; }
  ultimaFix = agora; ST.pos = agora;
  $('#posTxt').textContent = 'localização ativa'; render(); atualizarRodape();
  return agora;
}
async function permissaoLocal() { if (!NATIVO) return; const p = await Geo.checkPermissions().catch(() => null); if (!p || p.location !== 'granted') await Geo.requestPermissions({ permissions: ['location'] }); }
async function posicao() {
  if (NATIVO) { await permissaoLocal(); const p = await Geo.getCurrentPosition({ enableHighAccuracy: true, timeout: 15000, maximumAge: 5000 }); return registrarFix(p.coords); }
  if (!navigator.geolocation) throw new Error('sem localização neste navegador');
  return new Promise((ok, erro) => navigator.geolocation.getCurrentPosition(p => ok(registrarFix(p.coords)), () => erro(new Error('localização negada')), { enableHighAccuracy: true, timeout: 15000, maximumAge: 5000 }));
}
async function vigiar(ligar) {
  if (ligar && vigia == null) {
    if (NATIVO) { await permissaoLocal(); vigia = await Geo.watchPosition({ enableHighAccuracy: true }, (p, err) => { if (p) registrarFix(p.coords); }); }
    else if (navigator.geolocation) vigia = navigator.geolocation.watchPosition(p => registrarFix(p.coords), () => { }, { enableHighAccuracy: true });
  } else if (!ligar && vigia != null) {
    if (NATIVO) await Geo.clearWatch({ id: vigia }).catch(() => { }); else navigator.geolocation.clearWatch(vigia);
    vigia = null;
  }
}
const DE = n => { const x = n.toLowerCase(); return x === 'casa' ? 'de casa' : /^(trabalho|serviço|escritório|mercado|posto)$/.test(x) ? 'do ' + n : /^(academia|faculdade|escola|igreja|empresa|loja)$/.test(x) ? 'da ' + n : 'de ' + n; };
async function quantoFalta(destino) {
  if (!TOKEN) return 'Preciso estar conectado ao Supabase para isso, senhor.';
  let p; try { p = await posicao(); } catch (e) { return 'Não consegui sua localização. Verifique a permissão, senhor.'; }
  const r = await funcao('rota', { lat: p.lat, lng: p.lng, destino });
  const d = await r.json().catch(() => ({}));
  if (r.status === 404) return d.lugares?.length ? `Não conheço "${destino}". Tenho salvo: ${d.lugares.join(', ')}.` : `Não conheço "${destino}". Diga "salvar aqui como ${destino}" quando estiver lá.`;
  if (!r.ok) return 'Não consegui calcular a rota agora, senhor.';
  acende('#cLugares');
  const ritmo = p.speed != null && p.speed >= 3;
  const seg = ritmo ? d.distancia_m / p.speed : d.duracao_s;
  const base = `O senhor está a ${fmtDist(d.distancia_m)} ${DE(d.nome)}${d.fonte === 'linha_reta' ? ', em linha reta' : ''}.`;
  return seg ? `${base} ${ritmo ? 'No ritmo atual' : 'No trânsito normal'}, cerca de ${fmtTempo(seg)}.` : base;
}
async function salvarLugar(nome) {
  nome = String(nome || '').trim().replace(/[.!?]+$/, '');
  if (!nome) return 'Diga o nome do lugar, senhor.';
  if (!TOKEN) return 'Preciso estar conectado ao Supabase para isso, senhor.';
  let p; try { p = await posicao(); } catch (e) { return 'Não consegui sua localização. Verifique a permissão, senhor.'; }
  try { await rpc('jarvis_lugar_salvar', { p_token: TOKEN, p_nome: nome, p_lat: p.lat, p_lng: p.lng }); } catch (e) { return 'Não consegui salvar o lugar, senhor.'; }
  await carregarLugares(); acende('#cLugares');
  return `Feito. Este lugar agora é "${nome}".`;
}
$('#salvarLugar').addEventListener('click', async () => { const n = $('#nomeLugar').value; $('#nomeLugar').value = ''; responder(await salvarLugar(n)); });
$('#lugares').addEventListener('click', e => { const b = e.target.closest('button[data-rota]'); if (b) executar('quanto falta até ' + b.dataset.rota); });

/* ---------------- controle do celular ---------------- */
async function volume(acao, percentual) {
  if (!NATIVO) return 'O volume só funciona no app do celular, senhor.';
  try { const r = await Cel.volume({ acao, percentual, passos: 2 }); return `Volume em ${r.percentual}%.`; } catch (e) { return 'Não consegui mudar o volume.'; }
}
async function midia(acao) {
  if (!NATIVO) return 'O controle de música só funciona no app do celular, senhor.';
  try { await Cel.midia({ acao }); return { proxima: 'Próxima música.', anterior: 'Música anterior.', pausar: 'Música pausada.', tocar: 'Tocando.', alternar: 'Feito.' }[acao]; } catch (e) { return 'Não consegui controlar a música.'; }
}

/* ---------------- voz do Jarvis (ElevenLabs via Supabase) + efeito ao vivo ---------------- */
let vctx = null, vsrc = null, falaId = 0, avisouVoz = false; const cacheAud = new Map();
function audioCtx() { if (!vctx) vctx = new (window.AudioContext || window.webkitAudioContext)(); return vctx; }
addEventListener('pointerdown', () => { try { audioCtx().resume(); } catch (e) { } }, { passive: true });
function cadeia(c) { // receita aprovada: corte em 200 Hz, +6 dB nos agudos, flanger leve, eco de 15 ms
  const ent = c.createGain();
  const hp = c.createBiquadFilter(); hp.type = 'highpass'; hp.frequency.value = 200; hp.Q.value = .707;
  const ag = c.createBiquadFilter(); ag.type = 'highshelf'; ag.frequency.value = 3000; ag.gain.value = 6;
  const fl = c.createDelay(.05); fl.delayTime.value = .002;
  const lfo = c.createOscillator(); lfo.frequency.value = .3; const lg = c.createGain(); lg.gain.value = .001; lfo.connect(lg).connect(fl.delayTime); lfo.start();
  const flw = c.createGain(); flw.gain.value = .5; const soma = c.createGain();
  const eco = c.createDelay(.1); eco.delayTime.value = .015; const ecg = c.createGain(); ecg.gain.value = .35;
  const saida = c.createGain(); saida.gain.value = .8;
  ent.connect(hp).connect(ag); ag.connect(soma); ag.connect(fl).connect(flw).connect(soma);
  soma.connect(saida); soma.connect(eco).connect(ecg).connect(saida);
  const an = c.createAnalyser(); an.fftSize = 256; saida.connect(an); an.connect(c.destination);
  return { ent, an, lfo };
}
async function vozJarvis(txt) {
  if (!TOKEN || !ST.sb) throw new Error('sem conexão');
  const c = audioCtx();
  if (c.state !== 'running') { try { await c.resume(); } catch (e) { } if (c.state !== 'running') throw new Error('gesto'); }
  let buf = cacheAud.get(txt);
  if (!buf) {
    const r = await funcao('falar', { texto: txt });
    if (!r.ok) { let m = ''; try { m = (await r.json()).erro; } catch (e) { } throw new Error(m || ('erro ' + r.status)); }
    buf = await c.decodeAudioData(await r.arrayBuffer());
    if (cacheAud.size > 40) cacheAud.clear(); cacheAud.set(txt, buf);
  }
  return buf;
}
function mostrar(txt) { $('#legenda').innerHTML = txt.split(' ').map(x => `<span>${esc(x)}</span>`).join(' '); $('#falaPiloto').textContent = txt; return [...$('#legenda').children]; }
function semVoz(sp) { // sem áudio: acende a legenda no ritmo de leitura
  setState('respondendo'); let i = 0;
  const t = setInterval(() => { if (sp[i]) sp[i].classList.add('on'); JV.target = 1; if (++i > sp.length) { clearInterval(t); setState('espera'); } }, 280);
}
let ultimaFala = '';
async function falar(txt) {
  ultimaFala = txt;
  if (NATIVO && pilotando && document.hidden) { mostrar(txt); Cel.falar({ texto: txt }).catch(() => { }); return; }
  const id = ++falaId, sp = mostrar(txt);
  if (vsrc) { try { vsrc.stop(); } catch (e) { } vsrc = null; }
  try {
    setState('processando');
    const buf = await vozJarvis(txt); if (id !== falaId) return;
    const c = vctx, ch = cadeia(c), s = c.createBufferSource(); s.buffer = buf; s.connect(ch.ent);
    vsrc = s; JV.an = ch.an; JV.freq = new Uint8Array(ch.an.frequencyBinCount);
    setState('respondendo'); s.start(); if (ST.voz !== true) { ST.voz = true; render(); }
    let k = 0; const tm = setInterval(() => { if (sp[k]) sp[k].classList.add('on'); k++; if (k >= sp.length) clearInterval(tm); }, Math.max(120, buf.duration * 1000 / sp.length));
    s.onended = () => { clearInterval(tm); try { ch.lfo.stop(); } catch (e) { } if (vsrc === s) { vsrc = null; JV.an = null; JV.freq = null; sp.forEach(x => x.classList.add('on')); setState('espera'); } };
  } catch (e) {
    if (id !== falaId) return;
    if (e.message !== 'gesto' && e.message !== 'sem conexão') { ST.voz = /n[ãa]o configurada/.test(e.message) ? 'falta a chave' : 'indisponível'; render(); }
    if (e.message === 'gesto') toast('Toque na tela uma vez para liberar a voz do Jarvis.');
    else if (ST.sb && !avisouVoz) { avisouVoz = true; toast('Voz Jarvis BR indisponível: ' + e.message); }
    semVoz(sp);
  }
}
// Resposta sem voz (volume/música): não interrompe o som que está tocando.
function responder(txt, silencioso) { if (silencioso) { const sp = mostrar(txt); sp.forEach(s => s.classList.add('on')); setState('espera'); } else falar(txt); }

/* ---------------- comandos ---------------- */
function saud() { const h = new Date().getHours(); return h < 12 ? 'Bom dia' : h < 18 ? 'Boa tarde' : 'Boa noite'; }
function textoPlacar() { const m = D.meta ?? META(new Date()), f = D.feitosHoje; return f >= m ? `Meta de hoje batida: ${f} de ${m} vídeos.` : `Hoje temos ${f} de ${m} vídeos. Falta${m - f > 1 ? 'm' : ''} ${m - f}.`; }
const rasc = () => D.fila.filter(v => v.e === 'rascunho').length;
function bomDia() { if (!ST.sb) return `${saud()}, senhor. Ainda não estou conectado aos seus dados.`; return `${saud()}, senhor. ${textoPlacar()} Há ${D.temasDisp} ${D.temasDisp === 1 ? 'tema disponível' : 'temas disponíveis'} no banco${rasc() ? ` e ${rasc()} em rascunho no TikTok` : ''}.`; }
const norm = s => s.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase().trim();
// Cada regra: [teste, ação]; a ação devolve texto ou {texto, silencioso}.
/* ---------------- cérebro (Bloco A) ---------------- */
let esperandoPergunta = false;
// "Pesquisa quem ganhou o jogo do Sport", "Procura na internet...", "Olha no Google...", "Pesquisa no Claude..."
const GATILHO_WEB = /^(?:(?:pesquisa|pesquise|procura|procure|busca|busque)(?:\s+(?:no claude|na internet|na web|no google|pra mim|ai))?|(?:olha|olhe|ve|veja)\s+(?:no claude|na internet|na web|no google))\b[\s,:.]*(.*)$/;
async function pesquisarWeb(pergunta) {
  pergunta = String(pergunta || '').trim().replace(/^(que|se|sobre)\s+/i, '');
  if (!pergunta) { esperandoPergunta = true; return 'O que devo pesquisar, senhor?'; }
  if (!TOKEN) return 'Preciso estar conectado ao Supabase para isso, senhor.';
  falar('Pesquisando, senhor.');
  try {
    const r = await funcao('pesquisar', { pergunta });
    const d = await r.json().catch(() => ({}));
    if (r.ok && d.resposta) return d.resposta;
    return r.status === 429 ? 'Acabaram as pesquisas de hoje, senhor.' : 'Não consegui pesquisar agora, senhor.';
  } catch (e) { return 'Sem conexão para pesquisar, senhor.'; }
}
async function anotar(fato) {
  fato = String(fato || '').trim().replace(/[.!]+$/, '');
  if (!fato) return 'O que devo anotar, senhor?';
  if (!TOKEN) return 'Preciso estar conectado ao Supabase para isso, senhor.';
  const titulo = fato.split(/\s+/).slice(0, 6).join(' ');
  try { await rpc('jarvis_ensinar', { p_token: TOKEN, p_titulo: titulo, p_texto: pt(fato.charAt(0).toUpperCase() + fato.slice(1)), p_tags: [], p_fonte: 'voz' }); } catch (e) { return 'Não consegui anotar, senhor.'; }
  return 'Anotado, senhor.';
}
// O cérebro devolve uma ação; cada ação vira a frase do comando fixo equivalente.
const ACOES = {
  meta: () => 'placar de hoje', tema: () => 'proximo tema', fila: () => 'como esta a fila', bom_dia: () => 'bom dia',
  repetir: () => 'pode repetir', piloto: () => 'modo pilotagem',
  rota: a => a.destino ? 'quanto falta ate ' + a.destino : null,
  volume: a => a.percentual != null ? 'volume em ' + a.percentual : (a.direcao || a.acao) === 'descer' ? 'abaixa o volume' : 'aumenta o volume',
  midia: a => ({ proxima: 'proxima musica', anterior: 'musica anterior', pausar: 'pausa a musica', tocar: 'toca a musica' }[a.musica || a.acao] || null),
  baixar: () => 'baixa esse video',
  jogo: a => a.time ? 'placar do ' + a.time : null,
};
// Placar de futebol (função "placar", ESPN pública). "placar"/"placar de hoje" sem time continua sendo a meta de vídeos.
const PLACAR_TIME = /^(?:e\s+)?(?:placar|resultado|jogo|como (?:esta|ta|foi) o jogo|quanto (?:esta|ta|foi)(?: o jogo)?|(?:qual o |quando e o )?(?:proximo|ultimo) jogo|quem ganhou o jogo|o \w+ ganhou|o \w+ joga quando)\s+(?:do|da|de|dos)\s+(.+?)\??$/;
const JOGOS_HOJE = /^(?:quais (?:sao )?os )?jogos (?:de )?hoje(?:\s+(?:da|do|na|no|pela|pelo)\s+(.+?))?\??$|^tem jogo hoje/;
async function placarFutebol(corpo) {
  if (!TOKEN) return 'Preciso estar conectado ao Supabase para isso, senhor.';
  try { const r = await funcao('placar', corpo); const d = await r.json().catch(() => ({})); return d.texto || 'Não consegui ver o placar agora, senhor.'; }
  catch (e) { return 'Sem conexão para ver o placar, senhor.'; }
}
function executarAcao(acao, args) {
  const frase = ACOES[acao] && ACOES[acao](args || {});
  const c = frase && CMDS.find(([teste]) => teste(norm(frase)));
  return c ? c[1](norm(frase), frase) : null;
}
// Camada 2: IA (Groq) pela função "pensar". Responde, executa um comando, anota ou pesquisa na web.
async function pensarIA(orig) {
  if (!TOKEN || !ST.sb) return null;
  const espera = setTimeout(() => falar('Um momento, senhor.'), 1800);
  try {
    if (NATIVO && (!ST.pos || Date.now() - ST.pos.t > 30 * 60 * 1000))
      await Promise.race([posicao(), new Promise(ok => setTimeout(ok, 2500))]).catch(() => { });
    const pos = ST.pos && Date.now() - ST.pos.t < 30 * 60 * 1000 ? { lat: ST.pos.lat, lng: ST.pos.lng } : {};
    const r = await funcao('pensar', { texto: orig, ...pos });
    const d = await r.json().catch(() => ({}));
    if (d.tipo === 'acao') return executarAcao(d.acao, d.args);
    if (d.texto) return d.texto;
    if (r.status === 429) return 'Acabou a cota da IA por hoje, senhor.';
    return null;
  } catch (e) { return null; } finally { clearTimeout(espera); }
}
// "Esquece isso" / "não era isso": desfaz a última frase que a IA ensinou ao cérebro.
async function esquecer() {
  if (!TOKEN || !ST.sb) return 'Ainda não estou conectado aos seus dados, senhor.';
  try {
    const r = await rpc('jarvis_esquecer', { p_token: TOKEN });
    return r?.apagou ? `Esquecido, senhor. Não vou mais ligar "${r.frase}" a essa ação.` : 'Não há nada aprendido para esquecer, senhor.';
  } catch (e) { return 'Não consegui esquecer agora, senhor.'; }
}
async function consultarCerebro(orig) {
  if (!TOKEN || !ST.sb) return null;
  let r; try { r = await rpc('jarvis_cerebro', { p_token: TOKEN, p_texto: orig }); } catch (e) { return null; }
  if (r?.tipo === 'fato') return r.texto;
  if (r?.tipo === 'acao' && ACOES[r.acao]) return executarAcao(r.acao, r.args);
  return null; // nao_sei: vai para a IA
}

const CMDS = [
  [t => GATILHO_WEB.test(t), t => pesquisarWeb(t.match(GATILHO_WEB)[1])],
  [t => /^(pode )?repet|^repete|o que (voce|vc) (disse|falou)|^(como|hein)\??$/.test(t), () => ultimaFala || 'Ainda não disse nada, senhor.'],
  [t => /^(esquece|esqueca)( isso| essa| o que (voce )?aprendeu)?$|^(nao|n) (era|e) (isso|essa)\b|^(voce )?entendeu errado$/.test(t.replace(/[.,!?]/g, '').trim()), () => esquecer()],
  [t => /^(anota|anote|lembra|lembre|guarda|guarde|grava|grave)\s+(ai\s+|pra mim\s+)?que\s+.+/.test(t), (t, orig) => anotar(orig.replace(/^\S+\s+(a[ií]\s+|pra mim\s+)?que\s+/i, ''))],
  [t => /^(bom dia|boa tarde|boa noite|resumo|briefing)/.test(t), () => { acende('#cPlacar'); return bomDia(); }],
  // Só salva lugar quando a frase deixa claro que é a posição atual ("salvar aqui como casa").
  [t => /(salv|grav|marc)\w*\s+(aqui|este lugar|esse lugar|onde estou|minha localizacao|a localizacao)\b.*\bcomo\s+(.+)/.test(t), (t, orig) => salvarLugar(orig.replace(/^.*\bcomo\s+/i, ''))],
  [t => PLACAR_TIME.test(t) && !/^(hoje|dia|canal|videos?|semana)$/.test(t.match(PLACAR_TIME)[1]), t => { acende('#cPlacar'); return placarFutebol({ time: t.match(PLACAR_TIME)[1] }); }],
  [t => JOGOS_HOJE.test(t), t => placarFutebol({ hoje: true, liga: (t.match(JOGOS_HOJE) || [])[1] || '' })],
  [t => /\btema/.test(t), () => { acende('#cTemas'); return ST.sb && D.proximoTema ? `Próximo tema: ${pt(D.proximoTema)} Restam ${D.temasDisp}.` : 'Ainda não tenho temas sincronizados, senhor.'; }],
  [t => /(placar|\bmeta\b|quantos videos)/.test(t), () => { acende('#cPlacar'); return ST.sb ? textoPlacar() : 'Ainda não estou conectado aos seus dados, senhor.'; }],
  [t => /\bfila\b|producao/.test(t), () => { acende('#cFila'); const p = D.fila.filter(v => v.e === 'pronto').length; return D.fila.length ? `Nos últimos registros: ${p} prontos, ${rasc()} em rascunho e ${D.fila.length - p - rasc()} postados.` : 'Nenhum vídeo registrado ainda, senhor.'; }],
  [t => !/\bvideo/.test(t) && /(quanto|quantos|qual|que distancia|distancia).*(falta|tempo|km|quilometro|distancia|longe|demora)/.test(t) || /^(e )?(pra|ate) (casa|o trabalho)/.test(t),
    (t, orig) => { const m = norm(orig).match(/(?:ate|pra|para|de|do|da)\s+(?:a |o |minha |meu |o meu |a minha )?([^?]+?)\??$/); const alvo = m ? m[1] : (D.lugares.find(l => t.includes(norm(l.nome)))?.nome || 'casa'); return quantoFalta(alvo); }],
  [t => /\b(conect|login|entra|logar)\w*\s+(n?[ao]\s+)?(conta\s+d[oa]\s+)?instagram/.test(t), async () => {
    if (!NATIVO) return 'Isso só funciona no app do celular, senhor.';
    await Cel.instagram({ acao: 'conectar' }).catch(() => { });
    return 'Entre com a conta secundária do Instagram, senhor.';
  }],
  [t => /(desconect|sair|tira)\w*\s+(d?o\s+)?instagram/.test(t), async () => {
    if (!NATIVO) return 'Isso só funciona no app do celular, senhor.';
    await Cel.instagram({ acao: 'desconectar' }).catch(() => { });
    ST.insta = false; render(); return 'Instagram desconectado do Jarvis.';
  }],
  [t => /^(baix|salv|grav)\w*\s+(esse|este|o|aquele)?\s*(video|reels?|link)/.test(t), async () => {
    if (!NATIVO) return 'Baixar vídeos só funciona no app do celular, senhor.';
    try { await Cel.baixar({}); return 'Baixando o vídeo do link copiado.'; } catch (e) { return 'Copie o link do vídeo primeiro, senhor, ou use Compartilhar e escolha Jarvis.'; }
  }],
  [t => /volume\s*(?:em|para|no|a|pra)?\s*(\d{1,3})/.test(t), async t => ({ texto: await volume('definir', Math.min(100, +t.match(/(\d{1,3})/)[1])), silencioso: true })],
  [t => /(aument|sobe|mais alto)/.test(t) && !/tema/.test(t), async () => ({ texto: await volume('subir'), silencioso: true })],
  [t => /(abaix|diminu|baixa|mais baixo)/.test(t), async () => ({ texto: await volume('descer'), silencioso: true })],
  [t => /(proxima|pula|passa|avanca)( a)?( musica| faixa)?$|proxima musica|muda(r)? (a )?musica|troca(r)? (a )?musica/.test(t), async () => ({ texto: await midia('proxima'), silencioso: true })],
  [t => /(musica anterior|volta( a)? musica|volta( a)? faixa|^anterior$)/.test(t), async () => ({ texto: await midia('anterior'), silencioso: true })],
  [t => /(pausa|para|parar)( a)? (musica|som)|^pausa(r)?$/.test(t), async () => ({ texto: await midia('pausar'), silencioso: true })],
  [t => /(toca|continua|solta|retoma)( a)? (musica|som)|^(toca|play|continua)$/.test(t), async () => ({ texto: await midia('tocar'), silencioso: true })],
  [t => /(modo )?pilotagem/.test(t), () => { modoPiloto(true); return 'Modo pilotagem ativado, senhor.'; }],
];
async function executar(texto) {
  const orig = String(texto || '').trim(); if (!orig) return;
  const t = norm(orig).replace(/^(ei,?\s*)?jarvis[,.]?\s*/, '');
  setState('processando'); $('#legenda').textContent = '“' + orig + '”';
  const limpo = orig.replace(/^(ei,?\s*)?jarvis[,.]?\s*/i, '');
  let r;
  try {
    if (esperandoPergunta) { esperandoPergunta = false; r = /^(cancela|deixa|esquece|nada)/.test(t) ? 'Cancelado, senhor.' : await pesquisarWeb(limpo); }
    else {
      const c = CMDS.find(([teste]) => teste(t));
      r = c ? await c[1](t, limpo) : (await consultarCerebro(limpo)) ?? (await pensarIA(limpo)) ?? 'Não consegui responder agora, senhor. Diga "pesquisa" e a pergunta, ou "anota que" para eu aprender.';
    }
  } catch (e) { r = 'Algo deu errado: ' + e.message; }
  if (typeof r === 'object') responder(r.texto, r.silencioso); else responder(r);
}
$('#form').addEventListener('submit', e => { e.preventDefault(); const i = $('#entrada'); executar(i.value); i.value = ''; i.blur(); });
$('#dicas').innerHTML = ['Bom dia', 'Quanto falta até casa?', 'Próxima música', 'Aumenta o volume', 'Próximo tema', 'Placar de hoje'].map(t => `<button type="button">${t}</button>`).join('');
$('#dicas').addEventListener('click', e => { if (e.target.tagName === 'BUTTON') executar(e.target.textContent); });

/* ---------------- ouvir (reconhecimento de voz) ---------------- */
let escutando = false, parcial = '', recWeb = null;
async function ouvir() {
  if (escutando) { pararDeOuvir(true); return; }
  if (vsrc) { try { vsrc.stop(); } catch (e) { } }
  if (NATIVO) {
    try {
      const disp = await Reconhecer.available(); if (!disp.available) { toast('Reconhecimento de voz indisponível neste celular.'); return; }
      const p = await Reconhecer.checkPermissions().catch(() => ({})); if (p.speechRecognition !== 'granted') await Reconhecer.requestPermissions();
      parcial = ''; escutando = true; setState('escutando'); mostrar('Pode falar, senhor.');
      await Reconhecer.removeAllListeners();
      await Reconhecer.addListener('partialResults', d => { parcial = d.matches?.[0] || parcial; $('#legenda').textContent = parcial; $('#falaPiloto').textContent = parcial; JV.target = Math.min(1, JV.target + .5); });
      await Reconhecer.addListener('listeningState', d => { if (d.status === 'stopped' && escutando) pararDeOuvir(true); });
      await Reconhecer.start({ language: 'pt-BR', maxResults: 1, partialResults: true, popup: false });
    } catch (e) { escutando = false; setState('espera'); toast('Não consegui ouvir: ' + (e.message || e)); }
    return;
  }
  const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (!SR) { toast('Este navegador não reconhece voz. Use o app ou o Chrome.'); return; }
  recWeb = new SR(); recWeb.lang = 'pt-BR'; recWeb.interimResults = true; parcial = ''; escutando = true; setState('escutando'); mostrar('Pode falar, senhor.');
  recWeb.onresult = e => { const r = e.results[e.results.length - 1]; parcial = r[0].transcript; $('#legenda').textContent = parcial; JV.target = 1; if (r.isFinal) pararDeOuvir(true); };
  recWeb.onerror = () => pararDeOuvir(false); recWeb.onend = () => { if (escutando) pararDeOuvir(true); };
  try { recWeb.start(); } catch (e) { pararDeOuvir(false); }
}
function pararDeOuvir(executarFala) {
  if (!escutando) return; escutando = false;
  if (NATIVO) Reconhecer.stop().catch(() => { }); else { try { recWeb && recWeb.abort(); } catch (e) { } recWeb = null; }
  const t = parcial.trim(); parcial = '';
  if (executarFala && t) executar(t); else { setState('espera'); if (!t) mostrar(''); }
}
$('#mic').addEventListener('click', ouvir);
$('#micGrande').addEventListener('click', () => { if (NATIVO && pilotando) Cel.ouvir().catch(() => ouvir()); else ouvir(); });

/* ---------------- modo pilotagem ---------------- */
let pilotando = false, leveAntes = false;
function atualizarRodape() { if (!pilotando) return; const p = ST.pos; $('#rodaPiloto').textContent = p ? (p.speed != null ? Math.round(p.speed * 3.6) + ' km/h' : 'localização ativa') : 'buscando localização…'; }
// Checklist do que falta liberar para a pilotagem funcionar só por voz (app do celular)
const ITENS_PILOTO = [
  ['microfone', 'Microfone', 'permissoes'], ['notificacoes', 'Notificações do Jarvis', 'permissoes'],
  ['leitor', 'Ler WhatsApp e ligações', 'leitor'], ['sobreposicao', 'Abrir o Maps sozinho', 'sobreposicao'],
  ['bateria', 'Não ser fechado pela bateria', 'bateria'], ['capacete', 'Botão do capacete', 'assistente']
];
async function checarPiloto() {
  if (!NATIVO) { $('#checkPiloto').innerHTML = ''; return; }
  let p; try { p = await Cel.permissoes(); } catch (e) { return; }
  $('#checkPiloto').innerHTML = ITENS_PILOTO.map(([k, nome, aj]) => {
    const ok = k === 'capacete' ? p.capacete > 0 : !!p[k];
    return `<li><span class="luz${ok ? ' ok' : ''}"></span><span class="t">${nome}</span>${ok ? '<span class="etq">ok</span>' : `<button class="btn" type="button" data-ajuste="${aj}">${k === 'capacete' ? 'Testar' : 'Liberar'}</button>`}</li>`;
  }).join('') + `<li><span class="luz${p.palavra ? ' ok' : ''}"></span><span class="t">"Ei, Járvis" sem tocar<small>Fale com a força no JAR, como no filme</small></span><button class="btn" type="button" data-ajuste="palavra" data-ligar="${!p.palavra}">${p.palavra ? 'Desligar' : 'Ligar'}</button></li>`;
}
if (NATIVO) {
  $('#checkPiloto').addEventListener('click', async e => {
    const b = e.target.closest('button[data-ajuste]'); if (!b) return;
    const aj = b.dataset.ajuste;
    if (aj === 'palavra') { await Cel.palavra({ ligar: b.dataset.ligar === 'true' }).catch(() => { }); return checarPiloto(); }
    if (aj === 'permissoes') await Cel.pedirPermissoes().catch(() => { });
    else if (aj === 'assistente') toast('Segure o botão principal do capacete por 2 segundos. Se o Android perguntar, escolha Jarvis e "Sempre".');
    else await Cel.abrirAjuste({ qual: aj }).catch(() => { });
    setTimeout(checarPiloto, 800);
  });
  Cel.addListener('comando', d => executar(d.texto));
  Cel.instagram({ acao: 'estado' }).then(r => { ST.insta = r.conectado; render(); }).catch(() => { });
  Cel.addListener('instagram', () => { ST.insta = true; render(); falar('Instagram conectado, senhor.'); });
  Cel.addListener('download', d => { const [estado, fala] = String(d.valor).split('|'); if (estado !== 'inicio') { toast(fala); if (!pilotando) falar(fala); } });
  Cel.addListener('capacete', () => { toast('Botão do capacete reconhecido.'); checarPiloto(); });
  Cel.addListener('pilotagem', d => { if (d.valor === 'desligada' && pilotando) modoPiloto(false, true); });
  document.addEventListener('visibilitychange', () => { if (!document.hidden && pilotando) checarPiloto(); });
}
async function modoPiloto(ligar, jaParou) {
  pilotando = ligar; $('#piloto').classList.toggle('on', ligar);
  if (NATIVO && !jaParou) {
    if (ligar) await Cel.pedirPermissoes().catch(() => { });
    Cel.pilotagem({ ligar, token: TOKEN, url: SB_URL, chave: SB_KEY }).catch(e => toast('Pilotagem: ' + (e.message || e)));
  }
  if (ligar) checarPiloto();
  if (ligar) { leveAntes = JV.leve; JV.leve = true; JV.onLeve && JV.onLeve(); } else { JV.leve = leveAntes; JV.onLeve && JV.onLeve(); }
  syncEf();
  if (NATIVO) Cel.telaLigada({ ligar }).catch(() => { });
  vigiar(ligar).catch(() => toast('Sem permissão de localização.'));
  atualizarRodape();
}
$('#bPiloto').addEventListener('click', () => modoPiloto(true));
$('#sairPiloto').addEventListener('click', () => modoPiloto(false));
$('#bAjustes').addEventListener('click', () => { if (NATIVO) Cel.abrirAjustesDoApp().catch(() => { }); else toast('Disponível no app do celular.'); });

/* ---------------- efeitos ---------------- */
const bEf = $('#bEfeitos');
function syncEf() { bEf.textContent = 'Efeitos: ' + (JV.leve ? 'leves' : 'altos'); bEf.setAttribute('aria-pressed', JV.leve); }
syncEf(); bEf.addEventListener('click', () => { JV.leve = !JV.leve; syncEf(); JV.onLeve && JV.onLeve(); });

/* ---------------- onda sonora ---------------- */
const oc = $('#onda'), og = oc.getContext('2d');
function onda() {
  const W = oc.clientWidth, H = oc.clientHeight, dpr = Math.min(devicePixelRatio || 1, 2);
  if (oc.width !== Math.round(W * dpr)) { oc.width = Math.round(W * dpr); oc.height = Math.round(H * dpr); }
  og.setTransform(dpr, 0, 0, dpr, 0, 0); og.clearRect(0, 0, W, H);
  const n = 48, bw = W / n, t = performance.now() / 1000, st = JV.state;
  if (JV.an) JV.an.getByteFrequencyData(JV.freq);
  let soma = 0;
  for (let i = 0; i < n; i++) {
    let v;
    if (JV.freq) v = JV.freq[Math.floor(i / n * JV.freq.length * .7)] / 255;
    else if (st === 'respondendo') v = JV.level * (.35 + .65 * Math.abs(Math.sin(i * .55 + t * 9))) * (1 - Math.abs(i - n / 2) / (n * .62));
    else if (st === 'escutando') v = (.25 + .25 * Math.sin(i * .4 + t * 6)) * (.6 + .4 * Math.sin(t * 3.1 + i)) * (.5 + JV.level);
    else if (st === 'processando') v = .18 + .15 * Math.sin(i * .9 - t * 12);
    else v = .05 + .04 * Math.sin(i * .35 + t * 1.6);
    v = Math.max(.03, Math.min(1, v)); soma += v;
    const h = v * H * .9; og.fillStyle = st === 'processando' ? 'rgba(255,154,61,.85)' : 'rgba(79,216,255,.85)';
    og.fillRect(i * bw + bw * .25, (H - h) / 2, bw * .5, h);
  }
  if (JV.freq) JV.target = Math.max(JV.target, Math.min(1, soma / n * 2.2));
  JV.level += (JV.target - JV.level) * .25; JV.target *= .9;
  requestAnimationFrame(onda);
}
onda();

/* ---------------- início ---------------- */
iniciar();
if (!TOKEN) setTimeout(() => { $('#veu').classList.add('on'); }, 600);
document.addEventListener('visibilitychange', () => { if (!document.hidden && TOKEN) carregar(); });
