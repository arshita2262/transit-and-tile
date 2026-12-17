import { useEffect,useState } from 'react';
import { Link } from 'react-router-dom';
import { useSession } from '../account/SessionContext';
import CatalogPhoto from '../booking/CatalogPhoto';
import { getSavedHotels } from '../../services/api';
import SaveHotelButton from './SaveHotelButton';

export default function SavedHotels() {
  const { actor,ready }=useSession();
  const [page,setPage]=useState(0);
  const [revision,setRevision]=useState(0);
  const [result,setResult]=useState(null);
  const active=actor?.role==='CUSTOMER';
  useEffect(()=>{
    if(!active)return;
    const controller=new AbortController();
    getSavedHotels(page,controller.signal).then((data)=>{
      if(!controller.signal.aborted)setResult({data,page,revision});
    }).catch((failure)=>{
      if(!controller.signal.aborted)setResult({error:failure.message,page,revision});
    });
    return ()=>controller.abort();
  },[active,page,revision]);
  if(!ready)return <p className="container py-4" role="status">Checking your account…</p>;
  if(!active)return <section className="container py-4"><h1>Saved hotels</h1>
    <p><Link to="/login">Sign in with a customer account</Link> to see and manage your saved hotels.</p>
  </section>;
  const view=result?.page===page&&result.revision===revision?result:null;
  return <section className="container py-4">
    <h1 className="h3">Saved hotels</h1>
    <p className="text-muted">Saving a hotel doesn’t reserve a room.</p>
    {!view&&<p role="status">Loading your saved hotels…</p>}
    {view?.error&&<p role="alert" className="alert alert-danger">{view.error}</p>}
    {view?.data&&<>
      <p role="status" className="small">{view.data.total} saved {view.data.total===1?'hotel':'hotels'}</p>
      {!view.data.items.length&&<p>No saved hotels on this page. <Link to="/search">Find a stay</Link></p>}
      <div className="d-grid gap-2">{view.data.items.map(hotel=><article className="border rounded p-2 d-flex flex-wrap align-items-center gap-3" key={hotel.hotelId}>
        <CatalogPhoto src={hotel.imageUrls[0]} alt={hotel.name} showFallbackLabel={false} style={{ width:'84px', height:'64px', objectFit:'cover' }}/>
        <div className="flex-grow-1">
          <h2 className="h6 mb-1">{hotel.active?<Link to={`/hotels/${hotel.hotelId}`}>{hotel.name}</Link>:hotel.name}</h2>
          <p className="small text-muted mb-0">{hotel.location}{!hotel.active&&' · Not accepting bookings'}</p>
        </div>
        <SaveHotelButton user={actor} id={hotel.hotelId} hotelName={hotel.name} saved onChange={()=>setRevision(n=>n+1)}/>
      </article>)}</div>
      {(view.data.totalPages>1||page>0)&&<nav className="d-flex gap-2 mt-3" aria-label="Saved hotel pages">
        <button className="btn btn-tt-outline btn-sm" disabled={!page} onClick={()=>setPage(page-1)}>Previous</button>
        <button className="btn btn-tt-outline btn-sm" disabled={page+1>=view.data.totalPages} onClick={()=>setPage(page+1)}>Next</button>
      </nav>}
    </>}
  </section>;
}
