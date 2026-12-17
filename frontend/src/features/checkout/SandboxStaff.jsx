import { useState } from 'react';
import { formatCurrency } from '../../utils/dateUtils';
import { Feedback,Field } from '../admin/AdminFields';
import { readForm,useStaffRead,useStaffWrite } from '../admin/adminHooks';

const reasonLabel={
  LATE_CAPTURE:'Test capture after room release',REFUND_REVIEW:'Refund evidence needs review',
  UNMATCHED_FACTS:'Result did not match the saved order',CONFLICTING_EVENT:'Event evidence conflict',
  ADDITIONAL_CAPTURE:'Additional capture needs review',CONFLICTING_CAPTURE:'Capture conflicted with previous state',
};

export default function SandboxStaff(){
  const [revision,setRevision]=useState(0);
  const {data,error}=useStaffRead('/sandbox-payments',revision);
  const {run,pending,notice}=useStaffWrite(()=>setRevision(n=>n+1));
  return <section aria-label="Sandbox payment exceptions">
    <h2 className="h4">Sandbox payment exceptions</h2>
    <p className="text-muted">Local simulation only. These amounts are not revenue, funds collected or refunded to real accounts.</p>
    <Feedback error={error} notice={notice}/>
    {data&&<>
      <dl className="row">
        {[['Simulated captures',formatCurrency(data.simulatedCaptures)],['Settled test refunds',formatCurrency(data.simulatedRefunds)],
          ['Test refunds in progress',formatCurrency(data.refundsInProgress)],['Open exceptions',data.unresolved]].map(([name,total])=>
          <div className="col-6 col-lg-3" key={name}><dt>{name}</dt><dd>{total}</dd></div>)}
      </dl>
      <form className="border rounded p-3 mb-3" onSubmit={event=>{
        event.preventDefault();
        run('/sandbox-payments/reconcile','POST',readForm(event),'Rechecked the local fixture ledger.');
      }}>
        <p className="small text-muted">Confirm your staff password above. This checks existing evidence; it cannot mark an order paid.</p>
        <Field name="reason" label="Reason for recheck (no personal details)" maxLength={300} required/>
        <button type="submit" className="btn btn-tt-outline" disabled={pending}>Reconcile local attempts</button>
      </form>
      <h3 className="h6">Recent exceptions</h3>
      {data.exceptions.length===0?<p>No test exceptions recorded.</p>:<ul className="list-group">
        {data.exceptions.map(item=><li key={item.id} className="list-group-item">
          {reasonLabel[item.reason]||'Needs review'} · {item.resolvedAt?'Resolved':'Open'} · {new Date(item.openedAt).toLocaleString('en-IN')}
        </li>)}
      </ul>}
    </>}
  </section>;
}
