'use strict';
// Exercises the bundled PDF.js and the same bridge script without Android or the network.
const assert = require('assert'), fs = require('fs'), vm = require('vm'), path = require('path');
const pdfjs = require('../../assets/pdf-import/pdf.min.js');
pdfjs.GlobalWorkerOptions.workerSrc = path.resolve(__dirname, '../../assets/pdf-import/pdf.worker.min.js');
function fixture() {
  const content = 'BT /F1 12 Tf 72 700 Td (OFFLINE PDF TEST) Tj ET';
  const objects = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>',
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
    '<< /Length ' + content.length + ' >>\nstream\n' + content + '\nendstream'
  ];
  let pdf='%PDF-1.4\n', offsets=[0];
  objects.forEach((o,i)=>{offsets.push(Buffer.byteLength(pdf));pdf+=(i+1)+' 0 obj\n'+o+'\nendobj\n';});
  const xref=Buffer.byteLength(pdf); pdf+='xref\n0 6\n0000000000 65535 f \n';
  for(let i=1;i<=5;i++) pdf+=String(offsets[i]).padStart(10,'0')+' 00000 n \n';
  pdf+='trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n'+xref+'\n%%EOF\n';
  return Buffer.from(pdf);
}
async function extract(bytes) {
  let rows=[], pages=0, completed=false;
  const bridge={ready(){}, begin(n){pages=n}, line(page,text){rows.push([page,text])}, pageDone(){},
    complete(){completed=true}, error(message){throw new Error(message)}};
  const window={PdfBridge:bridge,pdfjsLib:pdfjs};
  const context={window,atob,Uint8Array,isFinite}; vm.createContext(context);
  vm.runInContext(fs.readFileSync(path.resolve(__dirname, '../../assets/pdf-import/extract.js'),'utf8'),context);
  const base64=bytes.toString('base64');
  for(let i=0;i<base64.length;i+=40) window.pdfAppend(base64.slice(i,i+40));
  await window.pdfStart();
  assert(completed); assert.equal(pages,1); assert(rows.some(r=>r[0]===1 && r[1].includes('OFFLINE PDF TEST')));
}
extract(fixture()).then(()=>console.log('Passed: bundled offline PDF parser and extraction bridge')).catch(e=>{console.error(e);process.exitCode=1});
async function rangeTest() {
  let visited=[], rows=[], count=0, error='';
  const doc={numPages:3, async getPage(p){visited.push(p);return {async getTextContent(){return {items:[{str:'Page '+p,transform:[1,0,0,10,1,5],height:10}]};},cleanup(){}};},async destroy(){}};
  const bridge={ready(){},begin(n){count=n},line(p,t){rows.push(p)},pageDone(){},complete(){},error(m){error=m}};
  const window={PdfBridge:bridge,pdfjsLib:{getDocument(){return {promise:Promise.resolve(doc)}}}};
  const context={window,atob,Uint8Array,isFinite};vm.createContext(context);
  vm.runInContext(fs.readFileSync(path.resolve(__dirname, '../../assets/pdf-import/extract.js'),'utf8'),context);
  window.pdfAppend(Buffer.from('x').toString('base64')); await window.pdfStart(2,2);
  assert.deepStrictEqual(visited,[2]);assert.deepStrictEqual(rows,[2]);assert.equal(count,1);
  window.pdfAppend(Buffer.from('x').toString('base64')); await window.pdfStart(2,4);
  assert(error.includes('invalid')); console.log('Passed: PDF page-range selection and invalid-range rejection');
}
rangeTest().catch(e=>{console.error(e);process.exitCode=1});
