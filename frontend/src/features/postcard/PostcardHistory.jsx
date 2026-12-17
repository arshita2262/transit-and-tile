import { useEffect,useState } from 'react';
import { Link,useNavigate } from 'react-router-dom';
import { useSession } from '../account/SessionContext';
import { getBooking,getMyBookings } from '../../services/api';
import { formatDateDisplay } from '../../utils/dateUtils';
import { statusLabel } from '../stay/stayLabels';

export default function PostcardHistory({ onChoose }) {
  const {actor,ready}=useSession();
  const [page,setPage]=useState(0);
  const [list,setList]=useState({});
  const [error,setError]=useState('');
  const [opening,setOpening]=useState(false);
  const navigation=useNavigate();
  const customer=ready&&actor?.role==='CUSTOMER';
  useEffect(()=>{
    if(!customer)return;
    let current=true;
    getMyBookings('postcards',page).then(data=>{if(current)setList({data,page});}).catch(failure=>{
      if(current)setList({error:failure.message,page});
    });
    return ()=>{current=false;};
  },[customer,page]);
  if(!ready)return <p className="container py-4" role="status">Checking your account…</p>;
  if(!customer)return <section className="container py-4"><h1>Postcard history</h1>
    <p><Link to="/login">Sign in</Link> to see account postcards or <Link to="/my-bookings">verify a guest booking</Link>.</p>
  </section>;
  const view=list.page===page?list:null;
  return <section className="container py-4">
    <h1 className="h3">Postcard history</h1>
    <p className="text-muted">Reopen a postcard for one of your stays. A postcard is a keepsake, not a payment receipt or a live advisory.</p>
    {!view&&<p role="status">Loading your postcards…</p>}
    {(error||view?.error)&&<p className="alert alert-warning" role="alert">{error||view.error}</p>}
    {!view?.data?.items.length&&view?.data&&<p>No postcards on this page.</p>}
    <div className="d-grid gap-2">
      {view?.data?.items.map(stay=><article className="border rounded p-3 d-flex flex-wrap justify-content-between gap-2" key={stay.bookingReference}>
        <div><h2 className="h6">{stay.hotelName}</h2>
          <p className="small text-muted mb-0">{formatDateDisplay(stay.checkIn)} to {formatDateDisplay(stay.checkOut)} · {statusLabel(stay.status)}</p></div>
        <button className="btn btn-sm btn-tt-outline" disabled={opening} onClick={async()=>{
          setOpening(true);setError('');
          try{onChoose(await getBooking(stay.bookingReference));navigation('/confirmation');}
          catch(failure){setError(failure.message);}
          finally{setOpening(false);}
        }}>View postcard</button>
      </article>)}
    </div>
    {(page>0||view?.data?.totalPages>1)&&<nav className="d-flex gap-2 mt-3" aria-label="Postcard history pages">
      <button className="btn btn-sm btn-tt-outline" disabled={!page} onClick={()=>setPage(page-1)}>Previous</button>
      <button className="btn btn-sm btn-tt-outline" disabled={!view?.data||page+1>=view.data.totalPages} onClick={()=>setPage(page+1)}>Next</button>
    </nav>}
  </section>;
}
