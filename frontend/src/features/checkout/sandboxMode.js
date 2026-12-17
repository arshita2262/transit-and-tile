import { useEffect,useState } from 'react';
import { getSandboxMode } from '../../services/api';

export function useSandboxMode(){
  const [mode,setMode]=useState(null);
  useEffect(()=>{
    const controller=new AbortController();
    getSandboxMode(controller.signal).then(result=>{
      if(!controller.signal.aborted)setMode(result);
    }).catch(()=>{
      if(!controller.signal.aborted)setMode({ enabled:false,newCheckout:false });
    });
    return ()=>controller.abort();
  },[]);
  return mode;
}
