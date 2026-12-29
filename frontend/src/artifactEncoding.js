function decodificarArtefato(artefato) {
    if (!artefato) {
        return '';
    }

    const bytes = Uint8Array.from(atob(artefato.contentBase64), caractere => caractere.charCodeAt(0));
    const codificacao = (artefato.encoding || 'UTF-8').toLowerCase().replace(/_/g, '-');

    // O TextDecoder do navegador trata ISO-8859-1 como Windows-1252. Converta cada byte diretamente.
    if (['iso-8859-1', 'iso8859-1', 'latin1'].includes(codificacao)) {
        return Array.from(bytes, byte => String.fromCharCode(byte)).join('');
    }

    return new TextDecoder(codificacao, { fatal: true, ignoreBOM: true }).decode(bytes);
}

export { decodificarArtefato as decodeArtifact };
