// Núcleo 3D do Jarvis (Three.js): reage ao estado (window.JV.state) e ao nível do áudio (window.JV.level).
import * as THREE from 'three';
import {EffectComposer} from 'three/addons/postprocessing/EffectComposer.js';
import {RenderPass} from 'three/addons/postprocessing/RenderPass.js';
import {UnrealBloomPass} from 'three/addons/postprocessing/UnrealBloomPass.js';
import {OutputPass} from 'three/addons/postprocessing/OutputPass.js';
{
const JV=window.JV,palco=document.getElementById('palco'),cv=document.getElementById('nucleo');
const r=new THREE.WebGLRenderer({canvas:cv,antialias:true,alpha:true});
r.setPixelRatio(Math.min(devicePixelRatio||1,2));r.setClearColor(0x000000,0);
const cena=new THREE.Scene(),cam=new THREE.PerspectiveCamera(42,1,.1,100);cam.position.set(0,0,7);
const comp=new EffectComposer(r);comp.addPass(new RenderPass(cena,cam));
const bloom=new UnrealBloomPass(new THREE.Vector2(512,512),1.1,.55,.05);comp.addPass(bloom);comp.addPass(new OutputPass());

function textura(){const c=document.createElement('canvas');c.width=c.height=64;const g=c.getContext('2d');const gr=g.createRadialGradient(32,32,0,32,32,32);gr.addColorStop(0,'rgba(255,255,255,1)');gr.addColorStop(.3,'rgba(160,230,255,.9)');gr.addColorStop(1,'rgba(0,0,0,0)');g.fillStyle=gr;g.fillRect(0,0,64,64);return new THREE.CanvasTexture(c);}
const tex=textura();
const nucleo=new THREE.Group();cena.add(nucleo);

/* rede de pontos (esfera de Fibonacci) */
const N=2600,base=new Float32Array(N*3),pos=new Float32Array(N*3);
for(let i=0;i<N;i++){const y=1-(i/(N-1))*2,rr=Math.sqrt(1-y*y),th=Math.PI*(3-Math.sqrt(5))*i,R=1.15;base[i*3]=Math.cos(th)*rr*R;base[i*3+1]=y*R;base[i*3+2]=Math.sin(th)*rr*R;}
pos.set(base);
const gP=new THREE.BufferGeometry();gP.setAttribute('position',new THREE.BufferAttribute(pos,3));
const mP=new THREE.PointsMaterial({map:tex,color:0x6fe0ff,size:.05,transparent:true,opacity:.9,depthWrite:false,blending:THREE.AdditiveBlending});
const pontos=new THREE.Points(gP,mP);nucleo.add(pontos);

/* conexões (rede neural) */
const seg=[];for(let k=0;k<520;k++){const a=Math.floor(Math.random()*N);let melhor=-1,dm=1e9;for(let t=0;t<40;t++){const b=Math.floor(Math.random()*N);if(b===a)continue;const dx=base[a*3]-base[b*3],dy=base[a*3+1]-base[b*3+1],dz=base[a*3+2]-base[b*3+2],d=dx*dx+dy*dy+dz*dz;if(d<dm&&d>.01){dm=d;melhor=b;}}if(melhor>=0&&dm<.12)seg.push(a,melhor);}
const lp=new Float32Array(seg.length*3);
const gL=new THREE.BufferGeometry();gL.setAttribute('position',new THREE.BufferAttribute(lp,3));
const mL=new THREE.LineBasicMaterial({color:0x4fd8ff,transparent:true,opacity:.2,blending:THREE.AdditiveBlending,depthWrite:false});
nucleo.add(new THREE.LineSegments(gL,mL));
function atualizaLinhas(){for(let i=0;i<seg.length;i++){const s=seg[i];lp[i*3]=pos[s*3];lp[i*3+1]=pos[s*3+1];lp[i*3+2]=pos[s*3+2];}gL.attributes.position.needsUpdate=true;}

/* brilho interno */
const halo=new THREE.Sprite(new THREE.SpriteMaterial({map:tex,color:0x1f7fd0,transparent:true,opacity:.55,blending:THREE.AdditiveBlending,depthWrite:false}));halo.scale.set(4.2,4.2,1);cena.add(halo);
const miolo=new THREE.Mesh(new THREE.SphereGeometry(.55,32,32),new THREE.MeshBasicMaterial({color:0x0b4c8c,transparent:true,opacity:.5,blending:THREE.AdditiveBlending}));nucleo.add(miolo);

/* anéis com órbitas */
const aneis=[];
function anel(R,cor,tx,ty,arco,esp,vel,np){
  const g=new THREE.Group();g.rotation.set(tx,ty,0);cena.add(g);
  g.add(new THREE.Mesh(new THREE.TorusGeometry(R,.004,6,240),new THREE.MeshBasicMaterial({color:cor,transparent:true,opacity:.35,blending:THREE.AdditiveBlending})));
  const a=new THREE.Mesh(new THREE.TorusGeometry(R,esp,6,200,arco),new THREE.MeshBasicMaterial({color:cor,transparent:true,opacity:.95,blending:THREE.AdditiveBlending}));g.add(a);
  const op=new Float32Array(np*3),go=new THREE.BufferGeometry();go.setAttribute('position',new THREE.BufferAttribute(op,3));
  const orb=new THREE.Points(go,new THREE.PointsMaterial({map:tex,color:cor,size:.12,transparent:true,depthWrite:false,blending:THREE.AdditiveBlending}));g.add(orb);
  const fase=[...Array(np)].map(()=>Math.random()*Math.PI*2),vp=[...Array(np)].map(()=>.3+Math.random()*.6);
  aneis.push({g,a,R,vel,op,go,fase,vp});
}
anel(1.62,0x4fd8ff,1.25,.15,Math.PI*1.2,.012,.35,7);
anel(1.92,0xff9a3d,1.9,-.55,Math.PI*.55,.014,-.5,5);
anel(2.22,0x4fd8ff,1.05,.75,Math.PI*.35,.01,.22,9);

/* ondas de choque (escuta) */
const ondas=[...Array(5)].map(()=>{const m=new THREE.Mesh(new THREE.RingGeometry(.985,1,128),new THREE.MeshBasicMaterial({color:0x4fd8ff,transparent:true,opacity:0,blending:THREE.AdditiveBlending,side:THREE.DoubleSide,depthWrite:false}));cena.add(m);return {m,t:1};});
let proxOnda=0;function dispara(){const o=ondas.find(o=>o.t>=1);if(o){o.t=0;}}

/* parâmetros por estado */
const ALVO={espera:{gira:.12,anel:1,int:.25,cor:0x6fe0ff},escutando:{gira:.18,anel:1.4,int:.6,cor:0x8ff0ff},processando:{gira:.5,anel:4.5,int:.75,cor:0xffc27a},respondendo:{gira:.2,anel:1.6,int:.7,cor:0x9fe9ff}};
const atual={gira:.12,anel:1,int:.25};const cor=new THREE.Color(0x6fe0ff),corAlvo=new THREE.Color();
let mx=0,my=0;addEventListener('pointermove',e=>{mx=e.clientX/innerWidth-.5;my=e.clientY/innerHeight-.5;});

function leve(){const l=JV.leve;gP.setDrawRange(0,l?900:N);bloom.enabled=!l;r.setPixelRatio(l?1:Math.min(devicePixelRatio||1,2));tam();}
JV.onLeve=leve;

function tam(){const w=palco.clientWidth,h=palco.clientHeight;r.setSize(w,h,false);comp.setSize(w,h);cam.aspect=w/h;cam.position.z=w<520?8.4:7;cam.updateProjectionMatrix();}
const ro=new ResizeObserver(tam);ro.observe(palco);leve();

const rel=new THREE.Clock();let tt=0;
function quadro(){
  const dt=Math.min(rel.getDelta(),.05);tt+=dt;
  const A=ALVO[JV.state]||ALVO.espera,k=1-Math.pow(.02,dt);
  atual.gira+=(A.gira-atual.gira)*k;atual.anel+=(A.anel-atual.anel)*k;atual.int+=(A.int-atual.int)*k;
  corAlvo.setHex(A.cor);cor.lerp(corAlvo,k);mP.color.copy(cor);
  const lv=JV.level,proc=JV.state==='processando';
  nucleo.rotation.y+=atual.gira*dt;nucleo.rotation.x=Math.sin(tt*.2)*.15;
  const resp=1+Math.sin(tt*1.3)*.018+lv*.07;nucleo.scale.setScalar(resp);
  const amp=(JV.state==='respondendo'||JV.state==='escutando'?lv*.09:0)+(proc?.025:0);
  for(let i=0;i<N;i++){const n=1+amp*Math.sin(i*.37+tt*(proc?14:7));pos[i*3]=base[i*3]*n;pos[i*3+1]=base[i*3+1]*n;pos[i*3+2]=base[i*3+2]*n;}
  gP.attributes.position.needsUpdate=true;atualizaLinhas();
  mP.size=.045+lv*.018+atual.int*.01;mL.opacity=.12+atual.int*.22+lv*.2;
  halo.material.opacity=.3+atual.int*.25+lv*.18;miolo.material.opacity=.3+lv*.25;
  bloom.strength=.8+atual.int*.4+lv*.45;
  for(const a of aneis){a.g.rotation.z+=a.vel*atual.anel*dt;
    for(let j=0;j<a.fase.length;j++){a.fase[j]+=a.vp[j]*atual.anel*dt;a.op[j*3]=Math.cos(a.fase[j])*a.R;a.op[j*3+1]=Math.sin(a.fase[j])*a.R;a.op[j*3+2]=0;}
    a.go.attributes.position.needsUpdate=true;}
  if(JV.state==='escutando'){proxOnda-=dt;if(proxOnda<=0||lv>.55&&proxOnda<.25){dispara();proxOnda=.7;}}
  if(JV.state==='respondendo'&&lv>.8&&proxOnda<=0){dispara();proxOnda=.35;}proxOnda-=dt*.2;
  for(const o of ondas){if(o.t<1){o.t+=dt*.7;const s=1.2+o.t*2.4;o.m.scale.setScalar(s);o.m.material.opacity=(1-o.t)*.5;o.m.lookAt(cam.position);}else o.m.material.opacity=0;}
  cam.position.x+=(mx*.6-cam.position.x)*.03;cam.position.y+=(-my*.4-cam.position.y)*.03;cam.lookAt(0,0,0);
  if(!document.hidden){JV.leve?r.render(cena,cam):comp.render();}
  requestAnimationFrame(quadro);
}
quadro();
}
