import { useState,useEffect } from 'react';
import { useSearchParams } from 'react-router-dom';
import SearchBar from '../components/SearchBar';
import HotelCard from '../components/HotelCard';
import FilterDrawer from '../features/discovery/FilterDrawer';
import SaveHotelButton from '../features/engagement/SaveHotelButton';
import useSavedFlags from '../features/engagement/useSavedFlags';
import { useSession } from '../features/account/SessionContext';
import { findHotels } from '../services/api';

export default function SearchResults() {
  const [params,setParams]=useSearchParams();
  const query=params.toString();
  const { actor,ready }=useSession();
  const [state,setState]=useState(null);
  const [retry,setRetry]=useState(0);
  useEffect(()=>{
    if(!ready)return;
    const controller=new AbortController();
    // A hydrated session and an active effect own this query; discard discarded dev/remount effects before sending it.
    queueMicrotask(()=>{
      if(controller.signal.aborted)return;
      findHotels(query,controller.signal).then((page)=>{
        if(!controller.signal.aborted)setState({query,retry,page});
      }).catch((failure)=>{
        if(!controller.signal.aborted)setState({query,retry,error:failure.message});
      });
    });
    return ()=>controller.abort();
  },[ready,query,retry]);
  const current=state?.query===query&&state.retry===retry?state:null;
  const results=current?.page;
  const facets=results?.filters || state?.page?.filters;
  const favorites=useSavedFlags(actor,results?.items.map(hotel=>hotel.id)||[]);
  const dateIn=params.get('checkIn')||'',dateOut=params.get('checkOut')||'';
  const text=params.get('location')||'';

  function destination(criteria){
    const next=new URLSearchParams(params);next.delete('page');
    if(criteria.location)next.set('location',criteria.location);else next.delete('location');
    if(criteria.checkIn&&criteria.checkOut){
      next.set('checkIn',criteria.checkIn);next.set('checkOut',criteria.checkOut);
    }else{
      next.delete('checkIn');next.delete('checkOut');next.delete('availableOnly');
    }
    if(Boolean(dateIn)!==Boolean(criteria.checkIn)){next.delete('minPrice');next.delete('maxPrice');}
    setParams(next);
  }

  function changePage(page){
    const next=new URLSearchParams(params);
    if(page>0)next.set('page',page);else next.delete('page');
    setParams(next);
    window.scrollTo({top:0,behavior:'instant'});
  }

  return <div className="search-results-page py-4">
    <div className="container">
      <SearchBar key={text+'|'+dateIn+'|'+dateOut} initialLocation={text} initialCheckIn={dateIn} initialCheckOut={dateOut}
        compact allowUndated onSearch={destination}/>
      {dateIn&&dateOut&&<button type="button" className="btn btn-link btn-sm mb-2" onClick={()=>destination({location:text})}>Browse without dates</button>}
      <h1 className="h4 my-3">{text?`Stays in “${text}”`:'All stays'}</h1>
      <FilterDrawer query={params} facets={facets} onChange={setParams}/>
      {!current&&<p role="status">Checking stays…</p>}
      {current?.error&&<div role="alert" className="alert alert-warning">
        {current.error} <button type="button" className="btn btn-link p-0" onClick={()=>setRetry((v)=>v+1)}>Retry search</button>
      </div>}
      {results&&<>
        <p role="status" className="small text-muted">
          {results.total} {results.total===1?'stay':'stays'} · {results.priceBasis==='STAY_TOTAL'?'Prices for your dates':'Base price per night'}
          {results.totalPages>1?` · Page ${results.page+1} of ${results.totalPages}`:''}
        </p>
        {results.includesUnknown&&<p className="alert alert-warning py-2">Couldn’t check availability for some stays. Those offers can’t be booked from these results.</p>}
        {favorites.error&&<p className="small text-muted">{favorites.error}</p>}
        {!results.items.length&&<p className="alert alert-light">No stays on this page match those filters. Try clearing a filter or choosing other dates.</p>}
        <div className="d-grid gap-3">
          {results.items.map(hotel=>{
            const offer=hotel.offer;
            const status=offer.state==='UNDATED'?null:{
              available:offer.state==='AVAILABLE',unknown:offer.state==='UNKNOWN',categoryCount:hotel.availableCategories,
              offered:{id:offer.roomId,availability:{estimatedTotalPrice:offer.price}},
            };
            return <HotelCard key={hotel.id} hotel={hotel} horizontal availability={status}
              checkIn={dateIn} checkOut={dateOut} partySize={results.partySize}
              onRetryAvailability={()=>setRetry((v)=>v+1)}
              saveControl={<SaveHotelButton key={hotel.id} user={actor} id={hotel.id} hotelName={hotel.name}
                saved={favorites.flags?.has(hotel.id)} onChange={favorites.update}/>}/>;
          })}
        </div>
        {(results.totalPages>1||results.page>0)&&<nav className="d-flex gap-2 mt-3" aria-label="Search pages">
          <button className="btn btn-tt-outline" disabled={!results.page} onClick={()=>changePage(results.page-1)}>Previous</button>
          <button className="btn btn-tt-outline" disabled={results.page+1>=results.totalPages} onClick={()=>changePage(results.page+1)}>Next</button>
        </nav>}
      </>}
    </div>
  </div>;
}
