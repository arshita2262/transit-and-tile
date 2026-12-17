import { useState } from 'react';
import { downloadConfirmation } from '../../services/api';

export default function ConfirmationDocumentButton({ reference }) {
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  return <div>
    <button type="button" className="btn btn-sm btn-tt-outline" disabled={busy} onClick={async()=>{
      setBusy(true);setError('');
      try {
        const doc=await downloadConfirmation(reference);
        if(doc.type!=='application/pdf')throw new Error('The confirmation could not be downloaded as a PDF.');
        const url=URL.createObjectURL(doc);
        const link=document.createElement('a');
        link.href=url;link.download='stay-confirmation.pdf';
        document.body.appendChild(link);link.click();link.remove();
        setTimeout(()=>URL.revokeObjectURL(url),1000);
      }catch(failure){setError(failure.message);}
      finally{setBusy(false);}
    }}>{busy?'Preparing confirmation…':'Download confirmation PDF'}</button>
    {error&&<p role="alert" className="small text-danger mt-2 mb-0">{error}</p>}
  </div>;
}
