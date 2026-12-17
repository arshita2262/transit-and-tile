import { useEffect, useState } from 'react';
import { getSavedFlags } from '../../services/api';

export default function useSavedFlags(actor,ids) {
  const key=actor?.role==='CUSTOMER'?ids.join(','):'';
  const [result,setResult]=useState(null);
  useEffect(()=>{
    if(!key)return;
    const request=new AbortController();
    queueMicrotask(()=>{
      if(request.signal.aborted)return;
      getSavedFlags(key.split(','),request.signal).then((data)=>{
        if(!request.signal.aborted)setResult({key,saved:new Set(data.savedIds)});
      }).catch((error)=>{
        if(!request.signal.aborted)setResult({key,error:error.message});
      });
    });
    return ()=>request.abort();
  },[key]);
  return {
    flags:result?.key===key?result?.saved:null,
    error:result?.key===key?result?.error:null,
    update(id,saved){
      setResult((previous)=>{
        const next=new Set(previous?.key===key?previous.saved:[]);
        if(saved)next.add(id);else next.delete(id);
        return {key,saved:next};
      });
    },
  };
}
