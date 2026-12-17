import { useEffect, useState } from 'react';
import { adminChange, adminRead } from '../../services/api';

export function useStaffRead(path, revision = 0) {
  const key = path == null ? null : `${path}@${revision}`;
  const [result, setResult] = useState({});
  useEffect(() => {
    if (!path) return;
    const controller = new AbortController();
    adminRead(path, controller.signal).then((data) => {
      if (!controller.signal.aborted) setResult({ key,path,data,error:'' });
    }).catch((error) => {
      if (!controller.signal.aborted) setResult({ key,path,error:error.message });
    });
    return () => controller.abort();
  }, [path,key]);
  return result.key === key ? result : result.path===path&&result.data ? {...result,refreshing:true} : {};
}

export function useStaffWrite(onDone) {
  const [pending, setPending] = useState(false);
  const [notice,setNotice] = useState(null);
  async function run(path, method, body, ok, extraHeaders) {
    setPending(true);
    setNotice(null);
    try {
      const result = await adminChange(path,method,body,extraHeaders);
      setNotice({ text: ok });
      onDone?.(result);
      return result;
    } catch (error) {
      setNotice({ text: error.fieldErrors?.length ? error.fieldErrors.join(' ') : error.message, failure: true });
    } finally {
      setPending(false);
    }
  }
  return { run,pending,notice };
}

export const staffQuery = (values) => new URLSearchParams(Object.fromEntries(
  Object.entries(values).filter(([,value]) => value != null && value !== ''),
)).toString();
export const readForm = (event) => Object.fromEntries(new FormData(event.currentTarget));
export const optionalNumber = (value) => value === '' || value == null ? null : Number(value);
export const listInput = (value) => value.split(/[,\n]/).map((item) => item.trim()).filter(Boolean);
export const daysAfter = (date, days) => {
  const copy = new Date(date + 'T00:00:00Z');
  copy.setUTCDate(copy.getUTCDate() + days);
  return copy.toISOString().slice(0, 10);
};
