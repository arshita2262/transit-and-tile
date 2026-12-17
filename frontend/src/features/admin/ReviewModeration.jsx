import { useState } from 'react';
import { Field,Feedback } from './AdminFields';
import { readForm,staffQuery,useStaffRead,useStaffWrite } from './adminHooks';

export default function ReviewModeration() {
  const [state,setState]=useState('PUBLISHED');
  const [page,setPage]=useState(0);
  const [revision,setRevision]=useState(0);
  const [selection,setSelection]=useState(null);
  const {data,error,refreshing}=useStaffRead('/reviews?'+staffQuery({state,page,size:15}),revision);
  const {run,pending,notice}=useStaffWrite(()=>{setRevision(n=>n+1);setSelection(null);});
  return <section aria-label="Review moderation">
    <h2 className="h4">Review moderation</h2>
    <p className="text-muted">Staff can hide or restore a verified review with a reason. They can’t edit its score or wording.</p>
    <label className="form-label" htmlFor="moderationState">Review visibility</label>
    <select id="moderationState" className="form-select mb-3" value={state} onChange={(event)=>{
      setState(event.currentTarget.value);setPage(0);setSelection(null);
    }}>
      <option value="PUBLISHED">Published</option><option value="HIDDEN">Hidden by staff</option><option value="WITHDRAWN">Withdrawn by guest</option>
    </select>
    <Feedback notice={notice} error={error}/>
    {!data&&!error&&<p role="status">Loading reviews…</p>}
    {data?.items.length===0&&<p>No reviews match this view.</p>}
    <div className="d-grid gap-3">
      {data?.items.map(review=><article key={review.id} className="border rounded p-3">
        <h3 className="h6">{review.hotelName} · {review.score}/5</h3>
        <p className="text-break" style={{whiteSpace:'pre-wrap'}}>{review.text}</p>
        {review.state!=='WITHDRAWN'&&<button type="button" className="btn btn-tt-outline btn-sm" onClick={()=>setSelection(review.id)}>
          {review.state==='HIDDEN'?'Restore review':'Hide review'}
        </button>}
        {selection===review.id&&<form className="mt-2" onSubmit={async(event)=>{
          event.preventDefault();const form=readForm(event);
          const hidden=review.state!=='HIDDEN';
          const result=await run('/reviews/'+review.id,'PATCH',{version:review.version,hidden,reason:form.reason},
            hidden?'Review hidden from public view.':'Review restored.');
          if(!result)setRevision(n=>n+1);
        }}>
          <Field label="Moderation reason (do not include personal details)" name="reason" id="reviewModerationReason" required maxLength={300}/>
          <button className="btn btn-tt-primary btn-sm me-2" disabled={pending||refreshing}>
            {review.state==='HIDDEN'?'Confirm restoration':'Confirm hide'}
          </button>
          <button type="button" className="btn btn-tt-outline btn-sm" onClick={()=>setSelection(null)}>Cancel</button>
        </form>}
      </article>)}
    </div>
    {(data?.totalPages>1||page>0)&&<nav className="d-flex gap-2 mt-3" aria-label="Moderation pages">
      <button className="btn btn-tt-outline btn-sm" disabled={!page} onClick={()=>{setPage(page-1);setSelection(null);}}>Previous</button>
      <button className="btn btn-tt-outline btn-sm" disabled={!data||page+1>=data.totalPages} onClick={()=>{setPage(page+1);setSelection(null);}}>Next</button>
    </nav>}
  </section>;
}
