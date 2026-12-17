import { useEffect,useRef,useState } from 'react';
import { Link,useNavigate } from 'react-router-dom';
import { downloadSandboxInvoice,getBooking,getSandboxCheckout,getSandboxInvoice,sandboxAction } from '../../services/api';
import { formatCurrency } from '../../utils/dateUtils';

const paymentLabel={
  NOT_STARTED:'Not started',CREATED:'Waiting for a test outcome',PROCESSING:'Awaiting verification',FAILED:'Test payment declined',
  EXPIRED:'Hold ended',CAPTURED:'Test capture verified',REQUESTED:'Requested',SETTLED:'Settled (simulated)',
};
const label=value=>paymentLabel[value]||value;

export function CheckoutPanel({ reference,onConfirmed }) {
  const [model,setModel]=useState(null);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  const [remaining,setRemaining]=useState(null);
  const [invoice,setInvoice]=useState(null);
  const token=useRef(0);
  const actionBusy=useRef(false);

  useEffect(()=>{
    const ctrl=new AbortController();
    const read=()=>{
      if(actionBusy.current)return;
      const version=++token.current;
      getSandboxCheckout(reference,ctrl.signal).then(data=>{
        if(!ctrl.signal.aborted&&token.current===version){
          setModel({...data,received:performance.now()});
          setError('');
        }
      }).catch(err=>{
        if(!ctrl.signal.aborted&&version===token.current){
          if([401,403,404].includes(err.status)){setModel(null);setInvoice(null);}
          setError(err.message);
        }
      });
    };
    read();
    const interval=setInterval(read,4500);
    window.addEventListener('focus',read);
    return ()=>{ctrl.abort();clearInterval(interval);window.removeEventListener('focus',read);};
  },[reference]);

  useEffect(()=>{
    if(model?.bookingStatus!=='PENDING')return;
    const tick=()=>setRemaining(Math.max(0,Math.ceil((Date.parse(model.expiresAt)-Date.parse(model.serverTime)
      -(performance.now()-model.received))/1000)));
    tick();
    const timer=setInterval(tick,1000);
    return ()=>clearInterval(timer);
  },[model]);

  async function act(action,body={}) {
    if(actionBusy.current)return;
    actionBusy.current=true;++token.current;setBusy(true);setError('');
    try{
      const next=await sandboxAction(reference,action,body);
      setModel({...next,received:performance.now()});
    }catch(failure){setError(failure.message);}
    finally{actionBusy.current=false;setBusy(false);}
  }
  async function openConfirmation() {
    setBusy(true);setError('');
    try{onConfirmed(await getBooking(reference));}catch(failure){setError(failure.message);}
    finally{setBusy(false);}
  }
  async function readInvoice() {
    setBusy(true);setError('');
    try{setInvoice(await getSandboxInvoice(reference));}catch(failure){setError(failure.message);}
    finally{setBusy(false);}
  }
  async function downloadInvoice() {
    setBusy(true);setError('');
    try{
      const blob=await downloadSandboxInvoice(reference);
      if(blob.type!=='application/pdf')throw new Error('The sandbox invoice is not available as a PDF.');
      const url=URL.createObjectURL(blob);
      const link=document.createElement('a');
      link.download='sandbox-invoice.pdf';link.href=url;document.body.appendChild(link);link.click();link.remove();
      setTimeout(()=>URL.revokeObjectURL(url),1000);
    }catch(failure){setError(failure.message);}
    finally{setBusy(false);}
  }

  const attempt=model?.attempts[0];
  const expired=model?.bookingStatus==='EXPIRED';
  const pending=model?.bookingStatus==='PENDING';
  const confirmed=model?.bookingStatus==='CONFIRMED';
  const atCutoff=remaining===0;
  const timer=pending&&remaining!=null?`${Math.floor(remaining/60)}:${String(remaining%60).padStart(2,'0')}`:null;
  return <section className="border rounded p-3 p-md-4 mt-3" aria-label="Sandbox checkout">
    <h2 className="h4">Sandbox payment</h2>
    <p className="text-muted">Simulated only. No card details are requested and no real money moves.</p>
    {error&&<p role="alert" className="alert alert-warning">{error}</p>}
    {!model&&!error&&<p role="status">Checking your hold and test payment…</p>}
    {model&&<>
      <p><strong>{label(model.state)}</strong> · {formatCurrency(model.total)} test value</p>
      {pending&&<p>{atCutoff?'The timer ended. The server will confirm the current status.':'One room is held until the timer ends.'}
        {timer&&<> Time remaining: <span className="font-monospace">{timer}</span>.</>}</p>}
      {expired&&<p role="status">This hold ended. The room was released and this reservation will not reopen.
        {model.state==='CAPTURED'?' The delayed test capture is reconciled separately.':''}</p>}
      {confirmed&&<p role="status">Your room is confirmed after server verification of the test result.</p>}
      {model.state==='FAILED'&&pending&&<p>The test was declined. You can try again while the same hold remains available.</p>}

      <div className="d-flex flex-wrap gap-2 mb-3">
        {model.canStart&&!atCutoff&&<button className="btn btn-tt-primary" disabled={busy} onClick={()=>act('order')}>{attempt?'Start another test attempt':'Start test payment'}</button>}
        {model.canSimulate&&attempt&&(!atCutoff||expired)&&<button className="btn btn-tt-primary" disabled={busy} onClick={()=>act('simulate',{attempt:attempt.id,fixture:'APPROVE'})}>
          {expired?'Complete delayed test payment':'Simulate success'}
        </button>}
        {model.canSimulate&&attempt&&pending&&!atCutoff&&<>
          <button className="btn btn-tt-outline" disabled={busy} onClick={()=>act('simulate',{attempt:attempt.id,fixture:'DECLINE'})}>Simulate decline</button>
          <button className="btn btn-tt-outline" disabled={busy} onClick={()=>act('simulate',{attempt:attempt.id,fixture:'DELAY'})}>Simulate a delay</button>
        </>}
        {attempt&&<button className="btn btn-tt-outline" disabled={busy} onClick={()=>act('verify')}>Verify test status</button>}
        {model.canRelease&&<button className="btn btn-tt-outline" disabled={busy} onClick={()=>act('release')}>Release this hold</button>}
        {confirmed&&onConfirmed&&<button className="btn btn-tt-primary" disabled={busy} onClick={openConfirmation}>Continue to confirmation</button>}
      </div>

      {model.attempts.length>0&&<details className="mb-3"><summary>Test payment history</summary>
        <ol className="mb-0">{[...model.attempts].reverse().map(a=><li key={a.id}>Attempt {a.attempt}: {label(a.status)}</li>)}</ol>
      </details>}
      {model.refunds.length>0&&<section className="mt-3" aria-label="Test refunds">
        <h3 className="h6">Test refunds</h3>
        <ul>{model.refunds.map(r=><li key={r.type}>{formatCurrency(r.amount)}: {label(r.status)}</li>)}</ul>
      </section>}
      {model.invoiceAvailable&&<div className="d-flex flex-wrap gap-2">
        <button type="button" className="btn btn-tt-outline" disabled={busy} onClick={readInvoice}>View sandbox invoice</button>
        <button type="button" className="btn btn-tt-outline" disabled={busy} onClick={downloadInvoice}>Download sandbox invoice PDF</button>
      </div>}
      {invoice&&<section aria-label="Accessible sandbox invoice" className="border mt-3 rounded p-3">
        <h3 className="h6">Sandbox invoice: simulated only</h3>
        <p>Not a payment receipt or tax invoice. {invoice.fixtureNumber}</p>
        <p>{invoice.traveller} · {invoice.hotel} / {invoice.room} · {invoice.checkIn} through {invoice.checkOut}</p>
        <ul>{invoice.lines.map((line,index)=><li key={index}>{line}</li>)}</ul>
        <p className="mb-0">Test amount: {formatCurrency(invoice.amount)}.</p>
      </section>}
    </>}
  </section>;
}

export default function PendingPayment({booking,onBookingChange}) {
  const nav=useNavigate();
  if(!booking?.holdExpiresAt)return <section className="container py-4">
    <h1 className="h3">Test checkout</h1>
    <p>Reopen the reservation from <Link to="/my-bookings">Manage booking</Link>. Signed-in customers can use the Test checkouts tab.</p>
  </section>;
  return <section className="container py-4" style={{maxWidth:'760px'}}>
    <h1 className="h3">Test checkout</h1>
    <p>{booking.hotelName} · {booking.roomName}</p>
    <p>Reference: <span className="font-monospace" style={{overflowWrap:'anywhere'}}>{booking.bookingReference}</span></p>
    <CheckoutPanel key={booking.bookingReference} reference={booking.bookingReference} onConfirmed={stay=>{
      onBookingChange(stay);nav('/confirmation',{replace:true});
    }}/>
    <Link className="btn btn-link mt-3" to="/my-bookings">Manage booking</Link>
  </section>;
}
