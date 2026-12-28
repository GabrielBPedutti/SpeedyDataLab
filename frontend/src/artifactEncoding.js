export function decodeArtifact(artifact){
 if(!artifact)return '';
 const bytes=Uint8Array.from(atob(artifact.contentBase64),character=>character.charCodeAt(0));
 const encoding=(artifact.encoding||'UTF-8').toLowerCase().replace(/_/g,'-');
 // Browser TextDecoder aliases ISO-8859-1 to Windows-1252. Keep the actual byte mapping.
 if(['iso-8859-1','iso8859-1','latin1'].includes(encoding))return Array.from(bytes,byte=>String.fromCharCode(byte)).join('');
 return new TextDecoder(encoding,{fatal:true,ignoreBOM:true}).decode(bytes);
}
