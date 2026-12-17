import { useEffect,useState } from 'react';
import { Link,useNavigate } from 'react-router-dom';
import { useSession } from '../account/SessionContext';
import { getBooking,getInbox,markNoticeRead } from '../../services/api';

export default function Inbox({ onOpenBooking }) {
  const {actor,ready}=useSession();
  const navigation=useNavigate();
  const [page,setPage]=useState(0);
  const [revision,setRevision]=useState(0);
  const [view,setView]=useState(null);
  const [error,setError]=useState('');
  const [pending,setPending]=useState(null);
  const customer=ready&&actor?.role==='CUSTOMER';
  useEffect(()=>{
    if(!customer)return;
    const controller=new AbortController();
    getInbox(page,controller.signal).then((data)=>{
      if(!controller.signal.aborted)setView({page,revision,data});
    }).catch(failure=>{
      if(!controller.signal.aborted)setView({page,revision,error:failure.message});
    });
    return ()=>controller.abort();
  },[customer,page,revision]);
  const current=view?.page===page&&view.revision===revision?view:null;

  async function mark(notice,openStay) {
    setError('');setPending(notice.id);
    try{
      if(!notice.readAt)await markNoticeRead(notice.id);
      if(openStay){
        const booking=await getBooking(notice.bookingReference);
        onOpenBooking(booking);
        navigation('/my-bookings');
      }else setRevision(n=>n+1);
    }catch(failure){setError(failure.message);}
    finally{setPending(null);}
  }

  if(!ready)return <p className="container py-4" role="status">Checking your account…</p>;
  if(!customer)return <section className="container py-4"><h1>Booking inbox</h1>
    <p><Link to="/login">Sign in as a customer</Link> to see account notices. Guest bookings are still available via <Link to="/my-bookings">Manage booking</Link>.</p>
  </section>;
  return <section className="container py-4">
    <h1 className="h3">Booking inbox</h1>
    <p className="text-muted">Updates for this account. Control optional reminders in <Link to="/profile">Profile</Link>.</p>
    {(error||current?.error)&&<p className="alert alert-warning" role="alert">{error||current.error}</p>}
    {!current&&<p role="status">Loading updates…</p>}
    {current?.data&&<>
      <p role="status" className="small">{current.data.unread} unread</p>
      {!current.data.items.length&&<p>No notices on this page.</p>}
      <ul className="list-group">
        {current.data.items.map(notice=><li key={notice.id} className="list-group-item d-flex flex-wrap align-items-center justify-content-between gap-2">
          <div>
            <strong>{notice.title}</strong>{!notice.readAt&&<span className="badge bg-primary ms-2">New</span>}
            <p className="text-muted small mb-0"><time dateTime={notice.createdAt}>{new Date(notice.createdAt).toLocaleString('en-IN')}</time></p>
          </div>
          <div className="d-flex gap-2">
            {notice.bookingReference&&<button className="btn btn-sm btn-tt-outline" disabled={pending!=null} onClick={()=>mark(notice,true)}>Open booking</button>}
            {!notice.readAt&&<button className="btn btn-sm btn-tt-outline" disabled={pending!=null} onClick={()=>mark(notice,false)}>Mark as read</button>}
          </div>
        </li>)}
      </ul>
      {(page>0||current.data.hasNext)&&<nav className="d-flex gap-2 mt-3" aria-label="Inbox pages">
        <button className="btn btn-sm btn-tt-outline" disabled={!page||pending!=null} onClick={()=>setPage(page-1)}>Previous</button>
        <button className="btn btn-sm btn-tt-outline" disabled={!current.data.hasNext||pending!=null} onClick={()=>setPage(page+1)}>Next</button>
      </nav>}
    </>}
  </section>;
}
