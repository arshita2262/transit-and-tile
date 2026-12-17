import { useEffect,useState } from 'react';
import { getVerifiedReviews } from '../../services/api';
import VerifiedRating from './VerifiedRating';

export default function VerifiedReviews({ hotelId }) {
  const [page,setPage]=useState(0);
  const [request,setRequest]=useState(0);
  const [result,setResult]=useState(null);
  useEffect(()=>{
    const controller=new AbortController();
    getVerifiedReviews(hotelId,page,controller.signal).then((data)=>{
      if(!controller.signal.aborted)setResult({data,page,request});
    }).catch((failure)=>{
      if(!controller.signal.aborted)setResult({error:failure.message,page,request});
    });
    return ()=>controller.abort();
  },[hotelId,page,request]);
  const view=result?.page===page&&result.request===request?result:null;
  return <section className="card p-3 p-md-4 my-4" aria-label="Verified reviews">
    <h2 className="h5">Verified reviews</h2>
    <p className="small text-muted">Only signed-in guests who completed a stay can leave a review.</p>
    {!view&&<p role="status">Loading reviews…</p>}
    {view?.error&&<p role="alert" className="alert alert-warning">{view.error} <button className="btn btn-link p-0" onClick={()=>setRequest(n=>n+1)}>Try again</button></p>}
    {view?.data&&<>
      <div className="mb-2"><VerifiedRating value={view.data.rating}/></div>
      <ul className="list-group list-group-flush">
        {view.data.items.map(item=><li className="list-group-item px-0" key={item.id}>
          <strong>★ {item.score}/5 · Verified guest</strong>{' '}
          <time className="small text-muted" dateTime={item.createdAt}>{new Date(item.createdAt).toLocaleDateString('en-IN')}</time>
          <p className="mb-0 mt-1 text-break" style={{whiteSpace:'pre-wrap'}}>{item.text}</p>
        </li>)}
      </ul>
      {(view.data.totalPages>1||page>0)&&<nav className="d-flex gap-2 mt-2" aria-label="Verified review pages">
        <button className="btn btn-tt-outline btn-sm" disabled={!page} onClick={()=>setPage(page-1)}>Previous</button>
        <button className="btn btn-tt-outline btn-sm" disabled={page+1>=view.data.totalPages} onClick={()=>setPage(page+1)}>Next</button>
      </nav>}
    </>}
  </section>;
}
