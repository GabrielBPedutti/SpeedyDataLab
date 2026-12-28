import React,{createContext,useContext} from 'react';
import {labelTitle} from './businessFields';
export const FieldCatalog=createContext([]);
export default function FieldLabel({label,children,...props}){const fields=useContext(FieldCatalog);return <label title={labelTitle(fields,label)} {...props}>{label}{children}</label>}
