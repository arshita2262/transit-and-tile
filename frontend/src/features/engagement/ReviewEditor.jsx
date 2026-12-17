import { useEffect,useState } from 'react';
import { changeMyReview,getMyReview,withdrawMyReview } from '../../services/api';

export default function ReviewEditor({ reference }) {
  const [state,setState]=useState(null);
  const [reload,setReload]=useState(0);
  const [pending,setPending]=useState(false);
  const [result,setResult]=useState(null);
  const [withdrawing,setWithdrawing]=useState(false);
  useEffect(()=>{
    const controller=new AbortController();
    getMyReview(reference,controller.signal).then((data)=>{
      if(!controller.signal.aborted)setState({data,reload});
    }).catch((failure)=>{
      if(!controller.signal.aborted)setState({error:failure.message,reload});
    });
    return ()=>controller.abort();
  },[reference,reload]);
  const view=state?.reload===reload?state:null;
  const review=view?.data?.review;
  if(view?.data&&!view.data.eligible&&!review)return null;
  return <section className="border-top pt-3 mt-3" aria-label="Your verified review">
    <h3 className="h6">Your verified review</h3>
    {!view&&<p role="status">Checking your review…</p>}
    {view?.error&&<p className="small text-danger" role="alert">{view.error}</p>}
    {result&&<p role={result.error?'alert':'status'} className={result.error?'small text-danger':'small text-success'}>{result.error||result.message}</p>}
    {review?.state==='HIDDEN'&&<p className="small text-muted">Staff hid this review. Your edits won’t make it public.</p>}
    {review?.state==='WITHDRAWN'&&<p className="small text-muted">You withdrew this review. It isn’t public.</p>}
    {view?.data?.eligible&&review?.state!=='WITHDRAWN'&&<form key={review?.version ?? 'new'} onSubmit={async(event)=>{
      event.preventDefault();
      const data=new FormData(event.currentTarget);
      setPending(true);setResult(null);
      try {
        const saved=await changeMyReview(reference,{score:Number(data.get('score')),text:data.get('text'),version:review?.version});
        setState({reload,data:{eligible:true,review:saved}});
        setResult({message:saved.state==='HIDDEN'?'Edits saved. This review is still hidden.':'Your verified review was saved.'});
      } catch(error) {
        setResult({error:error.message});
        if(error.status===409)setReload(n=>n+1);
      } finally {setPending(false);}
    }}>
      <label htmlFor="reviewScore" className="form-label">Your rating</label>
      <select id="reviewScore" name="score" className="form-select mb-2" defaultValue={review?.score??''} required>
        <option value="">Choose 1 to 5</option>
        {[1,2,3,4,5].map(score=><option key={score} value={score}>{score} / 5</option>)}
      </select>
      <label htmlFor="reviewText" className="form-label">Your review</label>
      <textarea id="reviewText" name="text" className="form-control mb-2" maxLength={2000} rows={3} defaultValue={review?.text??''} required/>
      <p className="small text-muted">Don’t include private contact information or booking references. Your name isn’t shown.</p>
      <button className="btn btn-tt-primary btn-sm me-2" disabled={pending}>{review?'Save review changes':'Publish verified review'}</button>
      {review&&<button type="button" className="btn btn-outline-danger btn-sm" disabled={pending} onClick={()=>setWithdrawing(true)}>Withdraw review</button>}
    </form>}
    {withdrawing&&review?.state!=='WITHDRAWN'&&<div className="alert alert-warning mt-2">
      <p>Withdraw this review from the public listing? It can’t be republished.</p>
      <button className="btn btn-outline-danger btn-sm me-2" disabled={pending} onClick={async()=>{
        setPending(true);setResult(null);
        try{
          const withdrawn=await withdrawMyReview(reference,review.version);
          setState({reload,data:{eligible:false,review:withdrawn}});
          setResult({message:'Review withdrawn.'});setWithdrawing(false);
        }catch(error){setResult({error:error.message});setWithdrawing(false);if(error.status===409)setReload(n=>n+1);}
        finally{setPending(false);}
      }}>Confirm withdrawal</button>
      <button className="btn btn-tt-outline btn-sm" disabled={pending} onClick={()=>setWithdrawing(false)}>Keep review</button>
    </div>}
  </section>;
}
