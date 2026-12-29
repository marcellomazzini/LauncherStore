/* Regras usadas pela TV e pelo painel. Sintaxe simples de propósito: muitas TVs têm WebView antigo. */
var REPO='marcellomazzini/LauncherStore';
var LIB=[['Disney+','disney-plus'],['Downloader','downloader'],['Globoplay','globo-play'],['LocalSend','local-send'],['Netflix','netflix'],['Nuvio','nuvio'],['Pluto TV','pluto-tv'],['Prime Video','primevideo'],['RetroArch','retro-arch'],['SaimoTV','saimotv'],['SmartTube','smart-tube'],['Spotify','spotify'],['TuneIn','tune-in'],['TV ao Vivo','tv-ao-vivo'],['UniTV','unitv'],['YouTube','youtube'],['Arquivos','arquivos'],['Google Drive','google-drive']];
/* Os 6 apps da tela inicial, nesta ordem. "@" é uma função da TV: o app muda conforme a marca. */
var SEIS=[
  ['TV ao Vivo','tv-ao-vivo','@tv',['com.google.android.tv','com.android.tv','com.mediatek.wwtv.tvcenter','org.droidtv.playtv','com.tcl.tv','com.sony.dtv.tvx'],/^(tv|livetv|tvaovivo|aovivo|canais|canaisaovivo|livechannels)$/],
  ['YouTube','youtube','com.google.android.youtube.tv',['com.google.android.youtube.tv','com.google.android.youtube','com.amazon.firetv.youtube'],/^youtube$/],
  ['Netflix','netflix','com.netflix.ninja',['com.netflix.ninja','com.netflix.mediaclient'],/^netflix$/],
  ['Spotify','spotify','com.spotify.tv.android',['com.spotify.tv.android','com.spotify.music'],/^spotify/],
  ['Arquivos','arquivos','@arquivos',['com.google.android.documentsui','com.android.documentsui','com.droidlogic.FileBrower','com.softwinner.TvdFileManager','com.lonelycatgames.Xplore','com.alphainventor.filemanager','com.cxinventor.file.explorer'],/arquivos|^files$|filemanager|fileexplorer|filebrowser|explorador/],
  ['Google Drive','google-drive','com.google.android.apps.docs',['com.google.android.apps.docs'],/^(google)?drive$/]];
/* Palavras separadas por vírgula. Acha a palavra inteira, sem ligar para acento, maiúscula ou plural com s. */
function solto(s){s=String(s||'').toLowerCase();if(s.normalize)s=s.normalize('NFD').replace(/[\u0300-\u036f]/g,'');return ' '+s.replace(/[^a-z0-9]+/g,' ').trim()+' '}
function palavras(s){return String(s||'').split(/[,;\n]/).map(function(p){return solto(p).trim()}).filter(Boolean)}
function temPalavra(t,l){t=solto(t);return l.some(function(p){return t.indexOf(' '+p+' ')>=0||t.indexOf(' '+p+'s ')>=0})}
var PESADAS='morte, morrer, morre, morreu, morto, morta, falece, faleceu, assassinato, assassino, assassina, assassinado, assassinada, homicídio, feminicídio, estupro, abuso sexual, tiroteio, baleado, baleada, esfaqueado, esfaqueada, acidente, tragédia, suicídio, corpo encontrado, sequestro';
function simples(s){s=String(s||'').toLowerCase();if(s.normalize)s=s.normalize('NFD');return s.replace(/[^a-z0-9]/g,'')}
function achaApp(p,apps){var i,j;for(i=0;i<p[3].length;i++)for(j=0;j<apps.length;j++)if(apps[j].pkg===p[3][i])return p[3][i];for(j=0;j<apps.length;j++)if(p[4].test(simples(apps[j].name)))return apps[j].pkg;return ''}
function appsPadrao(apps){return SEIS.map(function(p,i){return {id:i+1,pkg:achaApp(p,apps)||p[2],nome:p[0],ic:p[1]}})}
var FONTES={g1:'G1',uol:'UOL',forbes:'Forbes Brasil',infomoney:'InfoMoney',metropoles:'Metrópoles',leodias:'Portal Leo Dias',canaltech:'Canaltech',dgabc:'Diário do Grande ABC',folha:'Folha de S.Paulo',estadao:'Estadão',oglobo:'O Globo',terra:'Terra',r7:'R7',ig:'iG',veja:'Veja'};
/* Fontes que saíram da lista: quem já usava continua com elas, como link próprio. */
var EBC='https://agenciabrasil.ebc.com.br/rss/',FORA={ge:['ge','https://pox.globo.com/rss/ge/'],ultimas:['Agência Brasil',EBC+'ultimasnoticias/feed.xml'],economia:['Agência Brasil',EBC+'economia/feed.xml'],esportes:['Agência Brasil',EBC+'esportes/feed.xml']};
/* Rádios favoritas, com o link de compartilhar do TuneIn. */
var RADIOS=[['Classic Pan','seUu3'],['Antena 1','seAGM'],['Alpha','seldb'],['Scalla','seIod'],['Nova Brasil','selgc'],['Rock 89','seFet'],['Kiss','sekHv'],['Jovem Pan','seO42'],['Metropolitana','sekUX'],['Mix','seFER'],['Disney','sfy8p'],['Energia 97','sepNn'],['Gazeta','sekVI'],['Nativa','seO65'],['Band','sez7X'],['Transcontinental','selXA'],['Tomorrowland','sfA9L']];
function radioNome(l){for(var i=0;i<RADIOS.length;i++)if(new RegExp('tun\\.in/'+RADIOS[i][1]+'$').test(txt(l)))return RADIOS[i][0];return ''}
function ehTuneIn(l){return /^(https?:\/\/)?([\w-]+\.)*(tun\.in|tunein\.com)\//i.test(txt(l))}
var CORES={itens:'#ffffff',titulo:'#ffffff',destaque:'#d6d6da',fundo:'#111113'};
var LUGARES={tl:'Canto superior esquerdo',tr:'Canto superior direito',bl:'Canto inferior esquerdo',br:'Canto inferior direito',tc:'Centro do topo',bc:'Centro do rodapé'};
function esc(s){return String(s==null?'':s).replace(/[&<>"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]})}
function txt(s){return String(s==null?'':s).trim()}
function corOk(h){return /^#[0-9a-f]{6}$/i.test(h||'')}
function lum(h){function f(i){var c=parseInt(h.slice(i,i+2),16)/255;return c<=.03928?c/12.92:Math.pow((c+.055)/1.055,2.4)}return .2126*f(1)+.7152*f(3)+.0722*f(5)}
function contraste(a,b){var x=lum(a),y=lum(b);return (Math.max(x,y)+.05)/(Math.min(x,y)+.05)}
function padrao(c){
  c=c||{};
  var d={orient:'h',galeria:[],trans:'fade',posModo:'bloquear',nome:'',logo:'',logoO:'',logoM:'',cidade:'',insta:'',qrs:[],inicio:'home',espera:10};
  for(var k in d)if(c[k]===undefined||c[k]===null)c[k]=d[k];
  c.cores=Object.assign({},CORES,c.cores||{});
  c.noticias=Object.assign({manuais:[]},c.noticias||{v:2});
  /* Até a 1.6 havia uma fonte só. */
  var nt=c.noticias;if(!nt.fontes)nt.fontes=nt.rss?[{id:1,r:nt.rss,nome:nt.rssNome||'',link:nt.rssLink||''}]:[];delete nt.rss;delete nt.rssNome;delete nt.rssLink;
  nt.fontes.forEach(function(f){var v=FORA[f.r];if(v){f.r='outro';f.nome=v[0];f.link=v[1]}});
  c.nuvem=Object.assign({on:false,link:'',cada:10,modo:'juntos',seg:10,qr:0},c.nuvem||{});
  c.musica=Object.assign({on:false,fonte:'radio',radio:'',mp3:[],som:'mudo'},c.musica||{});
  /* Até a 1.3 havia um link só por serviço. */
  var ml=c.musica.listas=Object.assign({spotify:[],sc:[]},c.musica.listas||{});
  /* O YouTube Music saiu na 1.12: quem usava fica no TuneIn. */
  delete ml.ytm;delete c.musica.ytm;if(c.musica.fonte==='ytm')c.musica.fonte='radio';if(c.musica.base==='ytm')c.musica.base='radio';
  /* Até a 1.6 eram arquivos enviados pelo painel. */
  if(c.musica.fonte==='mp3')c.musica.fonte='sc';
  /* Rádio Corporativa: com um player em base, o SoundCloud vira locução entre as músicas, a cada tantos minutos. */
  if(['radio','spotify'].indexOf(c.musica.base)<0)c.musica.base='';
  /* Iniciar e pausar a Rádio Corporativa. Quem já usava continua ligado. */
  c.musica.ativa=c.musica.ativa!==false;c.musica.cada=Math.max(1,Math.min(240,+c.musica.cada||15));
  ['spotify'].forEach(function(f,i){var l=c.musica[f];if(typeof l==='string'&&l&&!ml[f].length)ml[f].push({id:i+1,nome:'',link:l});delete c.musica[f]});
  /* O som é escolhido em cada vídeo. Ligado, a música pausa enquanto ele toca. Até a 1.10 havia uma segunda opção na aba Música. */
  c.musica.som='pausa';if(c.qrPad===undefined)c.qrPad=0;
  delete c.quiosque;
  /* A live entra com som e a música pausa, a não ser que peçam o contrário (a partir da 1.11). */
  var lv=c.live||{};c.live={v:3,som:lv.v===3?lv.som!==false:true,todas:!!lv.todas};
  delete c.liveIg;
  /* posts.on: o feed do Instagram entra no lugar do conteúdo. Até a 1.5 ele se somava à galeria. */
  c.posts=Object.assign({on:false,qtd:10,tipo:'ambos',perfil:true,seg:12},c.posts||{});
  delete c.posts.legenda;
  if(c.posts.galeria!==undefined){if(c.galeria.length)c.posts.on=false;delete c.posts.galeria}
  c.prog=(c.prog||[]).map(function(p){return Object.assign({nome:'',on:true,de:'',ate:'',dias:[0,1,2,3,4,5,6],itens:[]},p)});
  /* data: campanha do calendário, com começo (d1) e fim (d2). Ficam depois dos horários do dia a dia. */
  c.prog.forEach(function(p){if(p.data){p.d1=p.d1||'';p.d2=p.d2||'';if(p.modo!=='so')p.modo='junto'}});
  c.prog=c.prog.filter(function(p){return !p.data}).concat(c.prog.filter(function(p){return p.data}));
  c.dolar=Object.assign({tipo:'ambos',info:false},c.dolar||{});
  delete c.ytModo;
  if(c.tema!=='dividida')c.tema='cheia';
  var dv=c.div=Object.assign({lado:'dir',larg:25,rod:true,alt:25,canto:'lado'},c.div||{}),dq=dv.q||{};dv.q={};
  /* pri: o quadro principal mostra o conteúdo ou um app da TV, com o banner e o rodapé por cima dele. */
  dv.pri=Object.assign({tipo:'midia',pkg:'',nome:''},dv.pri||{});
  ['lado','rod'].forEach(function(k){dv.q[k]=Object.assign({tipo:'midia',ajuste:'cover',qr:0,trans:'fade'},dq[k]||{});dv.q[k].itens=(dv.q[k].itens||[])});
  if(c.tvNome===undefined)c.tvNome='';if(c.avisar===undefined)c.avisar=true;if(c.player!=='pagina')c.player='tv';c.ag=Object.assign({logo:'',capa:''},c.ag||{});
  var it={logo:'tl',relogio:'tc',clima:'tr',noticias:'bl',qr:'bc',insta:'br',dolar:'tr'},o=c.itens||{};c.itens={};
  for(var n in it)c.itens[n]=Object.assign({on:false,pos:it[n]},o[n]||{});
  /* A lista de fontes é também a ordem. As manuais são uma linha dela, que pode aparecer mais de uma vez para revezar. */
  nt.fontes=nt.fontes.filter(function(f){return f.r!=='r7'}); /* o R7 parou de responder */
  if(!nt.fontes.some(function(f){return f.r==='manual'}))nt.fontes.push({id:'man',r:'manual'});
  /* Até a 1.7 tudo começava só com RSS e as manuais nunca apareciam. */
  if(!nt.v){nt.v=2;if(nt.modo!=='manual')nt.modo='duas';
    [c.galeria,c.div.q.lado.itens,c.div.q.rod.itens].concat(c.prog.map(function(p){return p.itens})).forEach(function(l){l.forEach(function(x){if(x.t==='noticia'&&!x.fonteN&&(x.origem||'rss')==='rss')x.origem='duas'})})}
  /* Até a 1.10 a origem era escolhida no widget e em cada página. Agora cada notícia diz onde aparece: w = widget, t = conteúdo, 2 = os dois. */
  if(nt.v<3){nt.v=3;var pg=[],wm=nt.modo||'duas';
    [c.galeria,c.div.q.lado.itens,c.div.q.rod.itens].concat(c.prog.map(function(p){return p.itens})).forEach(function(l){l.forEach(function(x){if(x.t==='noticia'){var o=x.origem||(x.fonteN?'manual':'rss');pg.push(o);if(o!=='manual')x.fonteN=0;delete x.origem}})});
    var ond=function(tipo,outro){var w=wm!==outro,t=!pg.length||pg.some(function(o){return o!==outro});return w&&t?'2':w?'w':'t'};
    nt.fontes.forEach(function(f){if(f.r!=='manual'&&!f.onde)f.onde=ond('rss','manual')});nt.manuais.forEach(function(m){if(!m.onde)m.onde=ond('manual','rss')})}
  delete nt.modo;delete nt.rep;if(typeof nt.volta!=='number')nt.volta=1; /* horas até a mesma notícia poder voltar; 0 = nunca */
  nt.cada=+nt.cada||60;
  /* Fotos de reserva: ficam na própria fonte e entram quando a notícia vem sem foto ou com foto ruim. bloq: palavras que tiram a notícia da TV. */
  if(nt.gal){ /* na 1.22 as fotos ficavam em galerias separadas: vão para a fonte que usava, e nenhuma se perde */
    var so=nt.gal.filter(function(g){return g&&(g.fotos||[]).length}),rs=nt.fontes.filter(function(f){return f.r!=='manual'});
    rs.forEach(function(f){var g=so.filter(function(g){return g.id===+f.falta})[0];if(f.falta==='pula')f.pula=true;if(g&&!f.fotos){f.fotos=g.fotos.slice();g.usada=1}});
    so.forEach(function(g){if(g.usada)return;var f=rs.filter(function(f){return !(f.fotos||[]).length})[0]||rs[0];if(f)f.fotos=(f.fotos||[]).concat(g.fotos)});
    if(rs.length||!so.length)delete nt.gal;nt.fontes.forEach(function(f){delete f.falta});
  }
  nt.fontes.forEach(function(f){if(f.r!=='manual'&&!f.fotos)f.fotos=[]});
  nt.bloq=Object.assign({on:false,l:PESADAS},nt.bloq||{});
  return c;
}
function ehV(c){return c.orient!=='h'}
/* YouTube: horizontal só aceita vídeo normal; vertical só aceita Shorts. */
function cabe(x,c){return x.t!=='youtube'||!!x.short===ehV(c)}
function ytId(l){var m=/(?:[?&]v=|youtu\.be\/|\/shorts\/|\/embed\/|\/live\/)([\w-]{11})/.exec(l||'');return m&&/youtu/.test(l)?m[1]:''}
function link(s){s=txt(s);return s&&!/^[a-z][a-z0-9+.-]*:/i.test(s)?'https://'+s:s}
function qrTexto(q){
  var d=txt(q.dado);if(!d)return '';
  if(q.tipo==='Instagram'){if(/instagram\.com/i.test(d))return link(d);return 'https://www.instagram.com/'+d.replace(/^@/,'').replace(/\s/g,'')+'/'}
  if(q.tipo==='WhatsApp'){if(/wa\.me|whatsapp\.com/i.test(d))return link(d);var n=d.replace(/\D/g,'').replace(/^0+/,'');if(n.length<8)return '';return 'https://wa.me/'+(n.length<=11?'55'+n:n)}
  if(q.tipo==='Wi-Fi'){var e=function(s){return String(s).replace(/([\\;,:"])/g,'\\$1')},p=String(q.senha||'');return p&&p.length<8?'':'WIFI:T:'+(p?'WPA':'nopass')+';S:'+e(d)+';'+(p?'P:'+e(p)+';':'')+';'}
  if(q.tipo==='Pix')return d.replace(/[\r\n]+/g,'');
  if(q.tipo==='Outro')return d;
  return link(d);
}
/* QR code de um item: um dos cadastrados ou, com -2, um link só dele. */
function qrItem(x){return x.qr===-2?{tipo:'Outro',t:txt(x.qrT)||'Saiba mais',dado:x.qrL}:x.qr>0?achar(C.qrs,x.qr):null}
function qrBom(q){return !!(q&&txt(q.t)&&(q.img||qrTexto(q)))}
function qrSvg(t){
  try{qrcode.stringToBytes=qrcode.stringToBytesFuncs['UTF-8'];var q=qrcode(0,'M');q.addData(t);q.make();return q.createSvgTag({cellSize:1,margin:0,scalable:true})}catch(e){return ''}
}
function fontesOk(c){return c.noticias.fontes.filter(function(f){return f.r&&f.r!=='manual'&&(f.r!=='outro'||txt(f.link))&&(f.r!=='busca'||palavras(f.q).length)})}
function nomeFonte(f){return f.r==='busca'?'Google Notícias':f.r==='outro'?(txt(f.nome)||txt(f.link).replace(/^https?:\/\/(www\.)?/,'').replace(/\/.*$/,'')||'Notícias'):(FONTES[f.r]||'')}
/* Esta notícia ou fonte aparece ali? g: w = widget, t = conteúdo. */
function noLugar(o,g){return !o.onde||o.onde==='2'||o.onde===g}
/* Uma de cada lugar por vez: fonte 1, fonte 2, uma manual, fonte 1… A lista mais curta recomeça. */
function alterna(ls){
  var r=[],m=0,i;ls=ls.filter(function(l){return l.length});ls.forEach(function(l){m=Math.max(m,l.length)});
  for(i=0;i<m;i++)ls.forEach(function(l){r.push(l[i%l.length])});return r;
}
/* Uma fila por linha da lista, na ordem do painel. g: o lugar (w ou t). so: uma notícia manual fixa. */
/* Fotos que não serviram nesta TV (pequenas ou fora do ar), até a próxima leitura das notícias. */
var RUIM={};
/* A foto de reserva da fonte. A mesma notícia fica sempre com a mesma foto. */
function reservaNot(f,t){var l=f.fotos||[],h=parseInt(chaveNot(t).slice(-6),36)||0;return l.length?l[h%l.length]:null}
/* O que esta fonte põe na TV: sem as palavras barradas e com a foto resolvida. */
/* Na TV, a conta de cada fonte é feita uma vez e guardada até mudarem as notícias, a configuração ou as fotos ruins: refazer a cada troca travava aparelhos simples. */
var GUARDA=null;
function daFonte(c,f,g,rss){
  if(!GUARDA)return fazFonte(c,f,g,rss);
  if(GUARDA.c!==c||GUARDA.rss!==rss||GUARDA.ruim!==RUIM)GUARDA={c:c,rss:rss,ruim:RUIM,l:[]};
  for(var i=0,x;i<GUARDA.l.length;i++){x=GUARDA.l[i];if(x.f===f&&x.g===g&&x.b===c.noticias.bloq)return x.r}
  x={f:f,g:g,b:c.noticias.bloq,r:fazFonte(c,f,g,rss)};GUARDA.l.push(x);return x.r;
}
function fazFonte(c,f,g,rss){
  var so=f.r==='busca'?[]:palavras(f.so),nao=palavras(f.nao).concat(c.noticias.bloq.on?palavras(c.noticias.bloq.l):[]),vezes={},r=[];
  (rss||[]).forEach(function(x){if(x.img)vezes[x.img]=(vezes[x.img]||0)+1});
  (rss||[]).forEach(function(x){
    /* A TV ainda está abrindo a matéria para buscar a foto: espera, em vez de trocar pela galeria. */
    if(x.o!==f.id||(x.pend&&(f.pula||(f.fotos||[]).length))||(so.length&&!temPalavra(x.t,so))||(nao.length&&temPalavra(x.t,nao)))return;
    var i=x.img&&vezes[x.img]<3&&!(RUIM[x.img]&&g==='t')?x.img:'',rs=reservaNot(f,x.t),n={k:chaveNot(x.t),k2:x.l?chaveNot(x.l.replace(/[?#].*$/,'')):'',t:x.t,img:i||(rs?rs.u:''),f:x.s||nomeFonte(f),l:x.l||''};
    if(!i&&!rs&&f.pula)return;if(f.pula&&!rs)n.pula=1;if(rs){n.rs=rs;if(!i)n.il=1}r.push(n)});
  return r;
}
function legendaIl(n){return 'Imagem ilustrativa'+(n.rs&&txt(n.rs.c)?': '+txt(n.rs.c):'')}
function filasNot(c,g,rss,so){
  var man=manuaisOk(c).filter(function(m){return so?m.id===so:noLugar(m,g)}).map(function(m){return {k:'m'+m.id,t:m.t,img:m.img,f:'',l:link(m.l)}});
  if(so)return man.length?[{id:'man',man:true,l:man}]:[];
  return c.noticias.fontes.map(function(f){return f.r==='manual'?{id:String(f.id),man:true,l:man}:{id:String(f.id),l:noLugar(f,g)?daFonte(c,f,g,rss):[]}}).filter(function(f){return f.l.length});
}
/* Marca curta do título ou do link: a mesma notícia em outra fonte, ou com o título corrigido, conta como já vista. */
function chaveNot(s){var h=5381,g=52711,i,c;s=simples(s);for(i=0;i<s.length;i++){c=s.charCodeAt(i);h=(h*33^c)>>>0;g=(g*31+c)>>>0}return h.toString(36)+g.toString(36)}
function vistaNot(e,n){return Math.max(e.v.indexOf(n.k),n.k2?e.v.indexOf(n.k2):-1)}
/* A próxima notícia: a fila seguinte à última usada e, nela, a primeira que ainda não passou. Sem novas no RSS, volta a mais antiga, desde que tenha passado há mais de tantas horas. rep: volta sem esperar. */
function proximaNot(fs,e,o,horas,rep){
  var agora=Date.now(),i=0,j,n,q,p,m,r;for(j=0;j<fs.length;j++)if(fs[j].id===e.u[o])i=(j+1)%fs.length;
  for(n=0;n<fs.length;n++){
    q=fs[(i+n)%fs.length];r=null;m=1e9;
    for(j=0;j<q.l.length;j++){p=vistaNot(e,q.l[j]);if(p<0){r=q.l[j];break}if(p<m&&(q.man||rep||(horas>0&&Math.abs(agora-(e.h&&e.h[e.v[p]]||0))>=horas*3600000))){m=p;r=q.l[j]}}
    if(r)return {fi:q.id,n:r};
  }
  return null;
}
function passouNot(e,o,x){e.u[o]=x.fi;[x.n.k,x.n.k2].forEach(function(k){if(!k)return;var i=e.v.indexOf(k);if(i>=0)e.v.splice(i,1);e.v.push(k);if(!e.h)e.h={};e.h[k]=Date.now()});while(e.v.length>4000)delete e.h[e.v.shift()]}
function filasDe(c,x,rss){return filasNot(c,x.id==='w'?'w':'t',rss,x.fonteN)}
function noticiasDe(c,x,rss){return alterna(filasDe(c,x,rss).map(function(f){return f.l}))}
function manuaisOk(c){return c.noticias.manuais.filter(function(m){return txt(m.t)})}
function arroba(s){s=txt(s).replace(/^https?:\/\/(www\.)?instagram\.com\//i,'').replace(/[\/?].*$/,'');return s.replace(/^@+/,'')}
function achar(l,id){for(var i=0;i<l.length;i++)if(l[i].id===id)return l[i];return null}
function versao(s){var m=/(\d+)\.(\d+)/.exec(s||'');return m?[+m[1],+m[2]]:null}
/* Galeria da TV mais a pasta da nuvem. "so" sem nada baixado ainda usa a galeria, para a TV não ficar vazia. */
function postsTv(c,ig){return (ig||[]).map(function(x){return Object.assign({vis:true,som:false,qr:0,seg:c.posts.seg,post:true},x)})}
/* Só o Instagram: enquanto nada foi baixado, continua o conteúdo de sempre. */
function todos(c,nuv,ig){return c.posts.on&&(ig||[]).length?postsTv(c,ig):base(c,nuv)}
/* Itens do quadro principal e dos horários programados. */
function tudoDe(c){return c.prog.reduce(function(l,p){return l.concat(p.itens)},c.galeria)}
function usaDolar(c){return c.itens.dolar.on||c.dolar.info||tudoDe(c).some(function(x){return x.t==='dolar'})}
function usaPosts(c){return c.posts.on||(c.tema==='dividida'&&(c.div.q.lado.tipo==='posts'||c.div.q.rod.tipo==='posts'))}
/* Programação: o primeiro horário ligado que vale agora. Pode atravessar a meia-noite. */
function minutos(s){var m=/^(\d{1,2}):(\d{2})/.exec(s||'');return m?+m[1]*60+ +m[2]:-1}
function diaTxt(d){var z=function(n){return (n<10?'0':'')+n};return d.getFullYear()+'-'+z(d.getMonth()+1)+'-'+z(d.getDate())}
function noPeriodo(p,s){return !p.data||(!!p.d1&&!!p.d2&&s>=p.d1&&s<=p.d2)}
function valeAgora(p,d){
  var a=minutos(p.de),b=minutos(p.ate),n=d.getHours()*60+d.getMinutes(),w=d.getDay(),h=diaTxt(d);
  /* Campanha sem horário vale o dia todo. Com horário que passa da meia-noite, a madrugada ainda é do dia anterior. */
  if(p.data){
    if(a<0&&b<0)return p.on&&noPeriodo(p,h)&&p.dias.indexOf(w)>=0;
    if(!noPeriodo(p,a>=0&&b>=0&&a>b&&n<b?diaTxt(new Date(d.getFullYear(),d.getMonth(),d.getDate()-1)):h))return false;
  }
  if(!p.on||a<0||b<0||a===b)return false;
  if(a<b)return n>=a&&n<b&&p.dias.indexOf(w)>=0;
  return n>=a?p.dias.indexOf(w)>=0:n<b&&p.dias.indexOf((w+6)%7)>=0;
}
/* O que toma o lugar do conteúdo agora: primeiro as campanhas exclusivas, depois os horários do dia a dia. */
function progAgora(c,d){
  d=d||new Date();var i,p;for(i=0;i<c.prog.length;i++){p=c.prog[i];if(p.data&&p.modo==='so'&&valeAgora(p,d))return p}
  for(i=0;i<c.prog.length;i++)if(!c.prog[i].data&&valeAgora(c.prog[i],d))return c.prog[i];return null}
/* Itens das campanhas que entram junto com o conteúdo, espalhados por ele. */
function campanhas(c,d){return c.prog.reduce(function(l,p){return p.data&&p.modo!=='so'&&valeAgora(p,d||new Date())?l.concat(p.itens):l},[])}
function mistura(l,m){
  if(!m.length||!l.length)return l.length?l:m;
  var r=[],i,j=0,n=l.length;for(i=0;i<n;i++){r.push(l[i]);while(j<m.length&&(j+1)*n<=(i+1)*m.length)r.push(m[j++])}
  while(j<m.length)r.push(m[j++]);return r;
}
/* Cada item pode ter a versão para TV deitada e para TV em pé. Cada TV usa a sua. */
function emPe(x){return x.t==='youtube'?!!x.short:!!(x.w&&x.h&&x.h>x.w)}
function versaoDe(x,v){
  if(!x.alt||emPe(x)===v||emPe(x.alt)!==v)return x;
  return Object.assign({},x,{info:'',aviso:'',yt:'',url:'',thumb:'',short:false},x.alt,{id:x.id,alt:null});
}
function versoes(l,c){var v=ehV(c);return l.map(function(x){return versaoDe(x,v)})}
/* ---------- datas comemorativas do Brasil ---------- */
function pascoa(a){var g=a%19,c=Math.floor(a/100),h=(c-Math.floor(c/4)-Math.floor((8*c+13)/25)+19*g+15)%30,i=h-Math.floor(h/28)*(1-Math.floor(29/(h+1))*Math.floor((21-g)/11)),j=(a+Math.floor(a/4)+i+2-c+Math.floor(c/4))%7,l=i-j,m=3+Math.floor((l+40)/44);return new Date(a,m-1,l+28-31*Math.floor(m/4))}
/* n-ésimo dia da semana do mês. */
function nesimo(a,m,w,n){var d=new Date(a,m,1);return new Date(a,m,1+(w-d.getDay()+7)%7+(n-1)*7)}
/* [nome, dia da data, começo sugerido, fim sugerido] */
function datasBr(a){
  var p=pascoa(a),mae=nesimo(a,4,0,2),pai=nesimo(a,7,0,2),bf=nesimo(a,10,4,4),mais=function(d,n){return new Date(d.getFullYear(),d.getMonth(),d.getDate()+n)},D=function(m,d){return new Date(a,m-1,d)};bf=mais(bf,1);
  return [['Volta às aulas',D(2,1),D(1,15),D(2,10)],['Carnaval',mais(p,-47),mais(p,-57),mais(p,-47)],['Dia da Mulher',D(3,8),D(3,1),D(3,8)],['Dia do Consumidor',D(3,15),D(3,10),D(3,15)],['Páscoa',p,mais(p,-14),p],
    ['Dia das Mães',mae,D(5,1),mae],['Dia dos Namorados',D(6,12),D(6,1),D(6,12)],['Festa Junina',D(6,24),D(6,13),D(6,30)],['Dia dos Pais',pai,D(8,1),pai],['Dia do Cliente',D(9,15),D(9,8),D(9,15)],
    ['Dia das Crianças',D(10,12),D(10,1),D(10,12)],['Halloween',D(10,31),D(10,20),D(10,31)],['Black Friday',bf,mais(bf,-11),mais(bf,2)],['Natal',D(12,25),D(12,1),D(12,25)],['Ano Novo',new Date(a+1,0,1),D(12,26),new Date(a+1,0,1)]]
    .map(function(x){return {nome:x[0],dia:diaTxt(x[1]),de:diaTxt(x[2]),ate:diaTxt(x[3])}});
}
function base(c,nuv){
  var n=c.nuvem;if(!n.on)return c.galeria;
  var l=(nuv||[]).map(function(x){return Object.assign({vis:true,som:false,qr:n.qr,seg:n.seg},x)});
  return n.modo==='so'&&l.length?l:c.galeria.concat(l);
}
/* Playlists que dá para abrir, na ordem do painel. */
function playlistBoa(f,l){if(f==='sc')return /^(https?:\/\/)?(www\.|m\.)?soundcloud\.com\/[\w-]+\/[\w-]+/.test(txt(l));return /(playlist|album|artist)[/:][A-Za-z0-9]+/.test(l||'')}
/* De onde vem a música de verdade. */
function musFonte(m){return m.fonte==='sc'&&m.base?m.base:m.fonte}
function playlists(c,q){var f=q||musFonte(c.musica);return (c.musica.listas[f]||[]).map(function(x,i){return {id:x.id,link:x.link,nome:x.nome||(f==='sc'?(c.musica.base?'Locução ':'SoundCloud '):'Playlist ')+(i+1)}}).filter(function(x){return playlistBoa(f,x.link)})}
/* Tema "telas divididas": medidas de cada quadro, na tela de 1920x1080 (ou 1080x1920). */
function quadros(c){
  var v=ehV(c),W=v?1080:1920,H=v?1920:1080,d=c.div,o={W:W,H:H,pri:{x:0,y:0,w:W,h:H}};
  if(c.tema!=='dividida')return o;
  var l=d.lado==='nao'?0:Math.round(W*d.larg/100),r=d.rod?Math.round(H*d.alt/100):0,e=d.lado==='esq',int=d.canto==='rod';
  o.pri={x:e?l:0,y:0,w:W-l,h:H-r};
  if(l)o.lado={x:e?0:W-l,y:0,w:l,h:int?H-r:H};
  if(r)o.rod={x:e&&!int?l:0,y:H-r,w:int?W:W-l,h:r};
  return o;
}
/* Telas divididas: cada widget aparece uma vez só, em um dos quatro cantos da TV, dentro do quadro que fica naquele canto. */
function quadroDoCanto(c,p){var g=quadros(c),x=p[1]==='l'?1:g.W-1,y=p[0]==='t'?1:g.H-1;return ['lado','rod'].filter(function(k){var b=g[k];return b&&x>=b.x&&x<=b.x+b.w&&y>=b.y&&y<=b.y+b.h})[0]||'pri'}
function noQuadro(c,n){var g=quadros(c);function tem(t){return ['lado','rod'].some(function(k){return g[k]&&c.div.q[k].tipo===t})}
  return n==='noticias'?tem('noticias'):n==='dolar'?tem('info')&&!!c.dolar.info:/^(logo|relogio|clima|insta)$/.test(n)&&tem('info')}
/* Devolve o canto de cada widget ligado. Quem estava no centro vai para um canto livre; sem canto livre, fica vazio e não aparece.
   Quadros de notícias e de informações já têm texto nos cantos e ficam de fora. */
function cantos(c){
  var o={},usa={},ok=['tl','tr','br','bl'].filter(function(p){var k=quadroDoCanto(c,p);return k==='pri'||/^(midia|posts)$/.test(c.div.q[k].tipo)}),l=Object.keys(c.itens).filter(function(n){return c.itens[n].on&&!noQuadro(c,n)});
  l.forEach(function(n){var p=c.itens[n].pos;if(ok.indexOf(p)>=0&&!usa[p]){usa[p]=1;o[n]=p}});
  l.forEach(function(n){if(o[n])return;var p=ok.filter(function(k){return !usa[k]})[0]||'';usa[p]=1;o[n]=p});
  return o;
}
/* No banner e no rodapé vale o formato do quadro: em pé, só Shorts; deitado, só vídeo normal. */
function cabeQ(x,b){return x.t!=='youtube'||!!x.short===(b.h>b.w)}
function itensQuadro(q,b){return q.itens.filter(function(x){return x.vis!==false&&(x.t==='noticia'||(x.t==='youtube'?!!x.yt&&cabeQ(x,b):!!x.url))})}
