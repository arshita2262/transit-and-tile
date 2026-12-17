import RateEditor from '../pricing/RateEditor';
import { RoomCancellationPolicy } from './PolicyPanels';
import { useState } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { formatCurrency } from '../../utils/dateUtils';
import { Feedback,Field,Area } from './AdminFields';
import { listInput,optionalNumber,readForm,staffQuery,useStaffRead,useStaffWrite } from './adminHooks';
import StockCalendar from './StockCalendar';

function HotelForm({ hotel }) {
  const navigate=useNavigate();
  const { run,pending,notice }=useStaffWrite((result)=>navigate(`/admin/hotels/${result.id}`,{ state:{ refreshed:Date.now() } }));
  function submit(event){
    event.preventDefault();
    const f=readForm(event);
    const body={...f,stars:optionalNumber(f.stars),latitude:optionalNumber(f.latitude),longitude:optionalNumber(f.longitude),
      amenities:listInput(f.amenities),version:hotel?.version,active:f.active==='on'};
    if(hotel&&hotel.active!==body.active&&!window.confirm(`${body.active?'Activate':'Deactivate'} ${hotel.name}? Existing reservations will remain accessible.`)) return;
    run(hotel?`/hotels/${hotel.id}`:'/hotels',hotel?'PATCH':'POST',body,hotel?'Property saved.':'Draft property created.');
  }
  return <form onSubmit={submit}>
    <Feedback notice={notice} />
    <div className="row g-3">
      <div className="col-md-6"><Field label="Property name" name="name" id="hotelName" value={hotel?.name} maxLength={150} required /></div>
      <div className="col-md-6"><Field label="Property type" name="propertyType" id="propertyType" value={hotel?.propertyType} maxLength={32} placeholder="e.g. Boutique hotel" required /></div>
      <div className="col-md-6"><Field label="City" name="city" value={hotel?.city} maxLength={100} required /></div>
      <div className="col-md-6"><Field label="State or region" name="region" value={hotel?.region} maxLength={100} required /></div>
      <div className="col-md-6"><Field label="Street address" name="address" value={hotel?.address} maxLength={300} /></div>
      <div className="col-md-6"><Field label="Time zone" name="timeZone" value={hotel?.timeZone||'Asia/Kolkata'} maxLength={64} required /></div>
      <div className="col-md-4"><Field label="Check-in time" name="checkIn" type="time" value={hotel?.checkIn?.slice(0,5)||'14:00'} required /></div>
      <div className="col-md-4"><Field label="Check-out time" name="checkOut" type="time" value={hotel?.checkOut?.slice(0,5)||'11:00'} required /></div>
      <div className="col-md-4"><Field label="Star classification (optional)" name="stars" type="number" min={1} max={5} value={hotel?.stars} /></div>
      <div className="col-md-6"><Field label="Latitude (optional)" name="latitude" type="number" min={-90} max={90} step="0.000001" value={hotel?.latitude} /></div>
      <div className="col-md-6"><Field label="Longitude (optional)" name="longitude" type="number" min={-180} max={180} step="0.000001" value={hotel?.longitude} /></div>
    </div>
    <Area label="Property description" name="description" id="hotelDescription" value={hotel?.description} required />
    <Area label="Amenities, separated by commas or new lines" name="amenities" id="hotelAmenities" value={hotel?.amenities.join(', ')} />
    {hotel&&<div className="form-check mb-3">
      <input type="checkbox" className="form-check-input" id="hotelActive" name="active" defaultChecked={hotel.active} />
      <label htmlFor="hotelActive" className="form-check-label">Active and visible to guests</label>
      <p className="small text-muted">Opening a property requires its address and an active room category. Closing it stops new sales, not existing stays.</p>
    </div>}
    <Field label="Reason for property change" name="reason" id="hotelReason" maxLength={300} required />
    <button className="btn btn-tt-primary" disabled={pending}>{hotel?'Save property':'Create draft property'}</button>
  </form>;
}

export function PropertyList() {
  const [filters,setFilters]=useState({});
  const [page,setPage]=useState(0);
  const {data,error}=useStaffRead('/hotels?'+staffQuery({...filters,page,size:15}));
  return <>
    <div className="d-flex flex-wrap gap-2 justify-content-between align-items-center">
      <h2 className="h4">Properties</h2><Link to="/admin/hotels/new" className="btn btn-tt-primary">Add property</Link>
    </div>
    <form className="d-flex align-items-end gap-2 flex-wrap mt-3" onSubmit={(e)=>{e.preventDefault();setFilters(readForm(e));setPage(0);}}>
      <Field label="Name or location" name="q" maxLength={120}/>
      <div className="mb-3">
        <label htmlFor="filterActive" className="form-label">Visibility</label>
        <select name="active" id="filterActive" className="form-select"><option value="">All properties</option>
          <option value="true">Active</option><option value="false">Draft and inactive</option>
        </select>
      </div>
      <button className="btn btn-tt-outline mb-3">Filter</button>
    </form>
    <Feedback error={error} />
    {data?<div className="table-responsive"><table className="table">
      <thead><tr><th>Property</th><th>Location</th><th>Status</th></tr></thead>
      <tbody>{data.items.map((h)=><tr key={h.id}><td><Link to={`/admin/hotels/${h.id}`}>{h.name}</Link></td>
        <td>{[h.city,h.region].filter(Boolean).join(', ')}</td><td>{h.active?'Active':'Inactive'}</td></tr>)}</tbody>
    </table>{!data.total&&<p className="text-muted">No properties match.</p>}
      <button type="button" className="btn btn-link" disabled={page===0} onClick={()=>setPage((n)=>n-1)}>Previous</button>
      <button type="button" className="btn btn-link" disabled={(page+1)*15>=data.total} onClick={()=>setPage((n)=>n+1)}>Next</button>
    </div>:!error&&<p role="status">Loading properties…</p>}
  </>;
}

export function NewProperty() {
  return <><h2 className="h4">Add a property</h2><p className="text-muted">This creates an inactive draft.</p><HotelForm /></>;
}

function RoomEditor({ hotel,room,onChange }) {
  const { run,pending,notice }=useStaffWrite(onChange);

  function submit(event){
    event.preventDefault();
    const f=readForm(event);
    const body={...f,areaM2:optionalNumber(f.areaM2),nightlyPrice:Number(f.nightlyPrice),guestCapacity:Number(f.guestCapacity),
      initialUnits:optionalNumber(f.initialUnits),amenities:listInput(f.amenities),version:room?.version??hotel.version,
      active:f.active==='on'};
    if(room&&(room.active!==body.active||Number(room.nightlyPrice)!==body.nightlyPrice)
        &&!window.confirm(`Review ${room.name}: ${formatCurrency(room.nightlyPrice)} → ${formatCurrency(body.nightlyPrice)} per night. Save?`))return;
    run(room?`/rooms/${room.id}`:`/hotels/${hotel.id}/rooms`,room?'PATCH':'POST',body,room?'Room category saved.':'Draft category created.');
  }
  return <form className="border rounded p-3" onSubmit={submit}>
    <h4 className="h6">{room?`Edit ${room.name}`:'Add a room category'}</h4>
    <Feedback notice={notice} />
    <Field label="Category name" name="name" id="roomName" value={room?.name} maxLength={100} required />
    <Area label="Room description" name="description" id="roomDescription" value={room?.description} required />
    <div className="row g-3">
      <div className="col-md-6"><Field label="Bed configuration" name="bed" value={room?.bed} maxLength={80} required /></div>
      <div className="col-md-6"><Field label="Guest capacity per room" name="guestCapacity" type="number" value={room?.guestCapacity||2} min={1} max={30} required /></div>
      <div className="col-md-6"><Field label="Nightly price (INR)" name="nightlyPrice" id="roomPrice" type="number" value={room?.nightlyPrice}
        min="0.01" step="0.01" required /></div>
      <div className="col-md-6"><Field label="Room area in m² (optional)" name="areaM2" type="number" value={room?.areaM2} min="0.01" step="0.01" /></div>
    </div>
    {!room&&<Field label="Initial number of rooms" name="initialUnits" type="number" min={1} max={10000} required />}
    <Area label="Room amenities, separated by commas or new lines" name="amenities" id="roomAmenities" value={room?.amenities.join(', ')} />
    {room&&<div className="form-check mb-3"><input id="roomActive" name="active" type="checkbox" className="form-check-input"
      defaultChecked={room.active} /><label htmlFor="roomActive" className="form-check-label">Active category</label></div>}
    <Field label="Reason for room change" name="reason" id="roomReason" maxLength={300} required />
    <button className="btn btn-tt-primary" disabled={pending}>{room?'Save category':'Create draft category'}</button>
  </form>;
}

function PhotoUpload({ hotel,room,onChange }) {
  const [last,setLast]=useState(null);
  const {run,pending,notice}=useStaffWrite((result)=>{setLast(result);onChange?.();});
  function submit(event){
    event.preventDefault();
    const form=event.currentTarget;
    const data=new FormData(form);
    data.set(room?'roomId':'hotelId',room?.id??hotel.id);
    data.set('version',room?.version??hotel.version);
    run('/assets','POST',data,'Photo uploaded. Inactive properties and categories are not published.');
  }
  return <form className="border rounded p-3 mt-3" onSubmit={submit}>
    <h4 className="h6">{room?'Room photo':'Property photo'}</h4>
    <Feedback notice={notice} />
    <p className="small text-muted">JPEG or PNG, at most 5 MB. Use a photo you have permission to use.</p>
    <Field label="Select photo" name="file" id={room?'roomPhoto':'hotelPhoto'} type="file" accept="image/jpeg,image/png" required />
    <Field label="Photo description" name="alt" id={room?'roomAlt':'hotelAlt'} maxLength={180} required />
    <Field label="Display position (0 is first)" name="position" id={room?'roomPosition':'hotelPosition'} type="number" value={0} min={0} max={49} required />
    <Field label="Reason to add photo" name="reason" id={room?'roomPhotoReason':'hotelPhotoReason'} maxLength={300} required />
    <button className="btn btn-tt-outline" disabled={pending}>Upload photo</button>
    {last&&<p className="mb-0 mt-2"><a href={`/api/v1/admin/assets/${last.key}`} target="_blank" rel="noreferrer">Review uploaded photo</a></p>}
  </form>;
}

export function PropertyDetail({ refreshSignal=0 }) {
  const { id }=useParams();
  const location=useLocation();
  const [revision,setRevision]=useState(0);
  const [panel,setPanel]=useState('property');
  const [selected,setSelected]=useState('new');
  const {data:hotel,error,refreshing}=useStaffRead(`/hotels/${id}`,revision+refreshSignal+(location.state?.refreshed??0));
  const refresh=()=>setRevision((n)=>n+1);
  if(!hotel)return error?<Feedback error={error} />:<p role="status">Loading property…</p>;
  const room=hotel.rooms.find((r)=>String(r.id)===selected);
  return <>
    <p><Link to="/admin/hotels">Back to properties</Link></p>
    <h2 className="h4">{hotel.name}</h2>
    <p className="text-muted">{hotel.active?'Active property':'Inactive property'} · {hotel.rooms.length} categories · {hotel.reservedStays} recorded reservations</p>
    <div className="d-flex flex-wrap gap-2 mb-3">
      {[['property','Property details'],['rooms','Room categories'],['photos','Property photos']].map(([key,label])=>
        <button type="button" key={key} aria-pressed={panel===key} className={`btn ${panel===key?'btn-tt-primary':'btn-tt-outline'}`}
          onClick={()=>setPanel(key)}>{label}</button>)}
    </div>
    {refreshing&&<p className="small" role="status">Refreshing this property…</p>}
    <fieldset disabled={refreshing}>
    {panel==='property'&&<HotelForm key={hotel.version} hotel={hotel} />}
    {panel==='photos'&&<PhotoUpload hotel={hotel} onChange={refresh} />}
    {panel==='rooms'&&<>
      <div className="mb-3"><label htmlFor="inventoryRoom" className="form-label">Room category</label>
        <select id="inventoryRoom" className="form-select" value={selected} onChange={(e)=>setSelected(e.currentTarget.value)}>
          <option value="new">Add a new category</option>{hotel.rooms.map((r)=>
            <option key={r.id} value={r.id}>{r.name}{!r.active?' (inactive)':''}</option>)}
        </select>
      </div>
      <RoomEditor key={room?`${room.id}:${room.version}`:`new:${hotel.version}`} hotel={hotel} room={room} onChange={(result)=>{
        if(result?.id)setSelected(String(result.id));
        refresh();
      }} />
      {room&&<><PhotoUpload key={`photo:${room.id}`} hotel={hotel} room={room} onChange={refresh} />
        <RoomCancellationPolicy key={`policy:${room.id}`} room={room} onChange={refresh} />
        <RateEditor key={`pricing:${room.id}`} room={room} timeZone={hotel.timeZone} onChange={refresh} />
        <StockCalendar key={`stock:${room.id}`} room={room} timeZone={hotel.timeZone} onChange={refresh}/></>}
    </>}
    </fieldset>
  </>;
}
