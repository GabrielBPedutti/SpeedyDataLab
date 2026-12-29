import React, { createContext, useContext } from 'react';
import { labelTitle as tituloDoRotulo } from './businessFields';

const CatalogoDeCampos = createContext([]);

export default function RotuloDoCampo({ label: rotulo, children: conteudoFilho, ...propriedades }) {
    const campos = useContext(CatalogoDeCampos);

    return (
        <label title={tituloDoRotulo(campos, rotulo)} {...propriedades}>
            {rotulo}
            {conteudoFilho}
        </label>
    );
}

export { CatalogoDeCampos as FieldCatalog };
