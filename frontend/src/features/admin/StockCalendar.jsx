import { useState } from 'react';
import { formatDateDisplay,getTodayString } from '../../utils/dateUtils';
import { daysAfter,readForm,staffQuery,useStaffRead,useStaffWrite } from './adminHooks';
import { Feedback,Field } from './AdminFields';

export default function StockCalendar({ room,timeZone,onChange }) {
  const today=getTodayString(timeZone);
  const [range,setRange]=useState({ from:today,to:daysAfter(today,7) });
  const [revision,setRevision]=useState(0);
  const { data,error,refreshing }=useStaffRead(`/rooms/${room.id}/calendar?${staffQuery(range)}`,revision);
  const { run,pending,notice }=useStaffWrite(()=>{
    setRevision((n)=>n+1);
    onChange?.();
  });
  const available=data?.version!=null&&!refreshing;
  function changeRange(event){
    event.preventDefault();setRange(readForm(event));
  }
  function changeCapacity(event){
    event.preventDefault();
    const f=readForm(event);
    if(!window.confirm(`Set total capacity to ${f.units} from ${f.effectiveFrom}? Existing stays cannot be displaced.`))return;
    run(`/rooms/${room.id}/capacity`,'PUT',{...f,units:Number(f.units),version:data.version},'Capacity schedule saved.');
  }
  function block(event){
    event.preventDefault();
    const f=readForm(event);
    run(`/rooms/${room.id}/blocks`,'POST',{...f,units:Number(f.units),version:data.version},'Maintenance block saved.');
  }
  function release(event,id){
    event.preventDefault();
    const {reason}=readForm(event);
    if(!window.confirm('Release the remaining nights in this maintenance block? Earlier nights will stay on record.'))return;
    run(`/blocks/${id}`,'PATCH',{reason,version:data.version},'Remaining blocked nights released.');
  }
  return <section className="mt-4">
    <h3 className="h5">Inventory calendar · {room.name}</h3>
    <p className="text-muted small">End dates are excluded. Counts use hotel time ({timeZone}). Earlier capacity can be marked unrecorded.</p>
    <form className="row align-items-end g-2" onSubmit={changeRange}>
      <div className="col-sm-4"><Field label="Calendar from" name="from" id="calendarFrom" type="date" value={range.from} required /></div>
      <div className="col-sm-4"><Field label="Calendar to (excluded)" name="to" id="calendarTo" type="date" value={range.to} required /></div>
      <div className="col-sm-4 mb-3"><button className="btn btn-tt-outline">Show dates</button></div>
    </form>
    <Feedback notice={notice} error={error} />
    {!data&&!error&&<p role="status">Loading the inventory calendar…</p>}
    {data&&<>
      <div className="table-responsive">
        <table className="table table-sm align-middle">
          <caption className="caption-top">Stock by room category and night</caption>
          <thead><tr><th scope="col">Night</th><th scope="col">Capacity</th><th scope="col">Reserved</th>
            <th scope="col">Blocked</th><th scope="col">Free</th></tr></thead>
          <tbody>{data.nights.map((n)=><tr key={n.date}><th scope="row">{formatDateDisplay(n.date)}</th>
            <td title={n.capacityRecorded?'Recorded capacity':'Original baseline, earlier capacity not recorded'}>{n.capacity}
              {!n.capacityRecorded&&<span className="text-muted small"> (baseline)</span>}</td>
            <td>{n.reserved}</td><td>{n.blocked}</td><td className="fw-semibold">{n.free}</td></tr>)}</tbody>
        </table>
      </div>
      <div className="row g-3 my-2">
        <form className="col-lg-6" onSubmit={changeCapacity}>
          <div className="p-3 border rounded h-100">
            <h4 className="h6">Schedule a capacity change</h4>
            <Field label="Effective from" name="effectiveFrom" type="date" value={today} min={today} required />
            <Field label="New total rooms" name="units" id="capacityUnits" type="number" min={1} max={10000} required />
            <Field label="Reason for capacity change" name="reason" id="capacityReason" maxLength={300} required />
            <button className="btn btn-tt-primary" disabled={!available||pending}>Save capacity</button>
          </div>
        </form>
        <form className="col-lg-6" onSubmit={block}>
          <div className="p-3 border rounded h-100">
            <h4 className="h6">Block rooms for maintenance</h4>
            <Field label="First blocked night" name="from" id="blockFrom" type="date" value={range.from} min={today} required />
            <Field label="Block until (excluded)" name="to" id="blockTo" type="date" value={range.to} min={today} required />
            <Field label="Rooms to block" name="units" id="blockUnits" value={1} type="number" min={1} max={10000} required />
            <Field label="Reason for block" name="reason" id="blockReason" maxLength={300} required />
            <button className="btn btn-tt-primary" disabled={!available||pending}>Add maintenance block</button>
          </div>
        </form>
      </div>
      {data.blocks.length>0&&<div className="mt-3">
        <h4 className="h6">Blocks in this date range</h4>
        {data.blocks.map((b)=><div className="border rounded p-3 mb-2" key={b.id}>
          <strong>{b.units} blocked · {formatDateDisplay(b.start)} to {formatDateDisplay(b.end)}</strong>
          <p className="small mb-2">{b.reason}{b.releasedAt?' · Released':''}</p>
          {!b.releasedAt&&b.end>today&&<form className="d-flex flex-wrap gap-2 align-items-end" onSubmit={(event)=>release(event,b.id)}>
            <Field label="Reason to release" name="reason" id={`release-${b.id}`} maxLength={300} required />
            <button className="btn btn-tt-outline mb-3" disabled={pending||!available}>Release block</button>
          </form>}
        </div>)}
      </div>}
    </>}
  </section>;
}
