import OperationalReports from './OperationalReports';
import SandboxStaff from '../checkout/SandboxStaff';
import { useSandboxMode } from '../checkout/sandboxMode';
import ReviewModeration from './ReviewModeration';
import { useState } from 'react';
import Arrivals from './Arrivals';
import { CancellationPolicies } from './PolicyPanels';
import { Link,Navigate,NavLink,Route,Routes } from 'react-router-dom';
import { useSession } from '../account/SessionContext';
import { formatCurrency,getTodayString } from '../../utils/dateUtils';
import { NewProperty,PropertyDetail,PropertyList } from './CatalogPanels';
import { Feedback,Field } from './AdminFields';
import { daysAfter,readForm,staffQuery,useStaffRead,useStaffWrite } from './adminHooks';

function Overview() {
  const [day,setDay]=useState('');
  const [hotelId,setHotelId]=useState('');
  const {data:properties}=useStaffRead('/hotels?size=50');
  const {data,error}=useStaffRead('/overview?'+staffQuery({ hotelId,day,includeVerified:true }));
  const cards=data? [
    ['Properties',data.hotels,`${data.activeHotels} active`],
    ['Room categories',data.categories,`${data.activeCategories} on sale`],
    ['Confirmed stays',data.confirmed,`${data.cancelled} cancelled`],
    ['Scheduled arrivals',data.arrivals,data.day],
    ['Scheduled departures',data.departures,data.day],
    ['Confirmed booking value',formatCurrency(data.confirmedBookingValue),'No payment collected'],
  ]:[];
  return <>
    <h2 className="h4">Operations overview</h2>
    <div className="row g-2 mb-3">
      <div className="col-md-6">
        <label className="form-label" htmlFor="overviewHotel">Property</label>
        <select className="form-select" value={hotelId} onChange={(e)=>setHotelId(e.currentTarget.value)} id="overviewHotel">
          <option value="">All properties</option>{properties?.items.map((h)=><option key={h.id} value={h.id}>{h.name}</option>)}
        </select>
      </div>
      <div className="col-md-6"><label className="form-label" htmlFor="opsDay">Operating day (defaults to today)</label>
        <input id="opsDay" className="form-control" type="date" value={day} onChange={(e)=>setDay(e.currentTarget.value)} /></div>
    </div>
    <Feedback error={error} />
    {!data&&!error&&<p role="status">Loading dashboard…</p>}
    <div className="row g-3">
      {cards.map(([title,count,note])=><div className="col-6 col-lg-4" key={title}>
        <div className="card p-3 h-100">
          <span className="small text-muted">{title}</span><strong className="h4">{count}</strong><span className="small">{note}</span>
        </div>
      </div>)}
    </div>
    <p className="small text-muted mt-3">Scheduled dates are not proof that a guest checked in or out.</p>
    {data&&<section className="border rounded p-3 mb-4" aria-label="Verified seven-day metrics">
      <h3 className="h6">Verified seven-day metrics</h3>
      {data.verifiedMetrics?<p className="mb-2">
        {data.verifiedMetrics.from} to {data.verifiedMetrics.to} (end excluded) · {data.verifiedMetrics.firstConfirmations} first confirmations ·{' '}
        {formatCurrency(data.verifiedMetrics.bookedValue)} booked, not collected ·{' '}
        {data.verifiedMetrics.occupancyPercent==null?'Occupancy not available':`${Number(data.verifiedMetrics.occupancyPercent).toFixed(1)}% actual occupancy`}.
        {!data.verifiedMetrics.complete&&<> Stock history verified for {data.verifiedMetrics.knownCategoryNights} of {data.verifiedMetrics.expectedCategoryNights} category-nights.</>}
      </p>:<p className="mb-2">Verified metrics are not available for this selection.</p>}
      <Link to="/admin/reports">See report filters and trends</Link>
    </section>}
  </>;
}

function Customers() {
  const [filters,setFilters]=useState({});
  const [page,setPage]=useState(0);
  const [revision,setRevision]=useState(0);
  const {data,error}=useStaffRead('/users?'+staffQuery({...filters,page,size:15}),revision);
  const {run,pending,notice}=useStaffWrite(()=>setRevision((n)=>n+1));
  function setState(event,user){
    event.preventDefault();
    const { reason }=readForm(event);
    const enabled=user.state==='ACTIVE';
    if(!window.confirm(enabled?'Disable this customer and revoke their existing sessions?':'Re-enable this customer for a new sign-in?'))return;
    run(`/users/${user.id}`,'PATCH',{reason,state:enabled?'DISABLED':'ACTIVE',version:user.version},'Customer status updated.');
  }
  return <>
    <h2 className="h4">Customers</h2><p className="text-muted small">Email is masked. Disabling an account does not cancel its stays.</p>
    <form className="d-flex flex-wrap align-items-end gap-2" onSubmit={(event)=>{event.preventDefault();setFilters(readForm(event));setPage(0);}}>
      <Field label="Customer name or ID" name="q" id="customerQuery" maxLength={120} />
      <div className="mb-3"><label htmlFor="customerStatus" className="form-label">Status</label>
        <select id="customerStatus" name="state" className="form-select">
          <option value="">All</option><option>ACTIVE</option><option>DISABLED</option>
        </select>
      </div>
      <button className="btn btn-tt-outline mb-3">Filter</button>
    </form>
    <Feedback error={error} notice={notice}/>
    {data?.items.map((user)=><article className="border rounded p-3 mb-3" key={`${user.id}:${user.version}`}>
      <div className="d-flex flex-wrap gap-2 justify-content-between"><strong>{user.name}</strong><span>{user.state}</span></div>
      <p className="small text-muted">{user.maskedEmail} · {user.bookings} reservations</p>
      <form className="d-flex gap-2 flex-wrap align-items-end" onSubmit={(event)=>setState(event,user)}>
        <Field id={`customer-reason-${user.id}`} label="Reason for status change" name="reason" required maxLength={300}/>
        <button className="btn btn-tt-outline mb-3" disabled={pending}>{user.state==='ACTIVE'?'Disable customer':'Re-enable customer'}</button>
      </form>
    </article>)}
    {data?.total===0&&<p>No customers match.</p>}
    {!data&&!error&&<p role="status">Loading customers…</p>}
    {data&&<><button type="button" className="btn btn-link" disabled={page===0} onClick={()=>setPage((n)=>n-1)}>Previous</button>
      <button type="button" className="btn btn-link" disabled={(page+1)*15>=data.total} onClick={()=>setPage((n)=>n+1)}>Next</button></>}
  </>;
}

function AuditStream() {
  const utcToday=getTodayString('UTC');
  const [criteria,setCriteria]=useState({ from:daysAfter(utcToday,-6),to:daysAfter(utcToday,1) });
  const [cursors,setCursors]=useState([null]);
  const {data,error}=useStaffRead('/audit?'+staffQuery({...criteria,before:cursors.at(-1),size:20}));
  return <>
    <h2 className="h4">Audit log</h2>
    <p className="small text-muted">Changes are recorded with the staff account, time, reason, and before/after state. Viewing this log is also recorded. Do not enter guest contact details in reasons.</p>
    <form className="d-flex flex-wrap gap-2 align-items-end" onSubmit={(e)=>{e.preventDefault();setCriteria(readForm(e));setCursors([null]);}}>
      <Field label="From (UTC)" name="from" id="auditFrom" type="date" value={criteria.from} required />
      <Field label="To, excluded (UTC)" name="to" id="auditTo" type="date" value={criteria.to} required />
      <Field label="Staff ID (optional)" name="actor" type="number" min="1"/>
      <div className="mb-3"><label className="form-label" htmlFor="auditResource">Resource</label>
        <select id="auditResource" name="resource" className="form-select">
          <option value="">All resources</option><option>HOTEL</option><option>ROOM</option><option>USER</option><option>AUDIT</option>
        </select></div>
      <button className="btn btn-tt-outline mb-3">Filter audit log</button>
    </form>
    <Feedback error={error}/>
    {!data&&!error&&<p role="status">Loading audit log…</p>}
    {data?.items.map((entry)=><details className="border rounded p-3 mb-2" key={entry.id}>
      <summary><strong>{entry.action.replaceAll('_',' ')}</strong> · {entry.resource} {entry.resourceKey} · Staff {entry.actorId}</summary>
      <p className="small mb-1 mt-2">{new Date(entry.createdAt).toLocaleString()} · {entry.reason}</p>
      <pre className="bg-light p-2 small text-wrap" style={{ whiteSpace:'pre-wrap',overflowWrap:'anywhere' }}>
        {JSON.stringify(JSON.parse(entry.changes),null,2)}</pre>
    </details>)}
    {data?.items.length===0&&<p>No matching staff activity.</p>}
    {data&&<><button type="button" className="btn btn-link" disabled={cursors.length===1} onClick={()=>setCursors((items)=>items.slice(0,-1))}>Previous</button>
      <button type="button" className="btn btn-link" disabled={!data.nextBefore} onClick={()=>setCursors((items)=>[...items,data.nextBefore])}>Next</button></>}
  </>;
}

function Reconfirm() {
  const {run,pending,notice}=useStaffWrite();
  return <details className="mb-3 border rounded p-3">
    <summary>Reconfirm staff access</summary>
    <p className="small text-muted mt-2">Sensitive changes need a recent sign-in. Reconfirm here when prompted and retry the change.</p>
    <Feedback notice={notice} />
    <form onSubmit={async (event)=>{
      event.preventDefault();const form=event.currentTarget;const body=readForm(event);
      await run('/reauthenticate','POST',body,'Staff access reconfirmed.');form.reset();
    }}>
      <Field label="Staff password" name="password" type="password" required autoComplete="current-password" maxLength={72}/>
      <button className="btn btn-tt-outline" disabled={pending}>Confirm password</button>
    </form>
  </details>;
}

export default function AdminLayout() {
  const {actor,ready}=useSession();
  const sandbox=useSandboxMode();
  if(!ready)return <p className="container py-5" role="status">Checking staff access…</p>;
  if(!actor)return <Navigate to="/login" replace />;
  if(actor.role!=='PLATFORM_ADMIN')return <section className="container py-5">
    <h1 className="h3">Staff access only</h1><p>This account doesn’t have permission to open the staff workspace.</p>
    <Link to="/my-bookings">Back to My Bookings</Link>
  </section>;
  return <section className="container py-4">
    <header className="mb-3 pb-3 border-bottom">
      <div className="small text-primary fw-semibold text-uppercase">Transit &amp; Tile · Platform administration</div>
      <h1 className="h2">Staff workspace</h1>
      <nav className="d-flex gap-2 flex-wrap mt-3" aria-label="Staff sections">
        {[['/admin','Overview'],['/admin/hotels','Properties'],['/admin/stays','Arrivals and departures'],['/admin/policies','Cancellation policies'],['/admin/users','Customers'],['/admin/reviews','Reviews'],['/admin/reports','Reports'],...(sandbox?.enabled?[['/admin/sandbox-payments','Sandbox payments']]:[]),['/admin/audit','Audit log']].map(([path,label])=>
          <NavLink end={path==='/admin'} className={({isActive})=>`btn ${isActive?'btn-tt-primary':'btn-tt-outline'}`}
            to={path} key={path}>{label}</NavLink>)}
      </nav>
    </header>
    <Reconfirm />
    <Routes>
      <Route index element={<Overview />} />
      <Route path="hotels" element={<PropertyList />} />
      <Route path="hotels/new" element={<NewProperty />} />
      <Route path="hotels/:id" element={<PropertyDetail />} />
      <Route path="stays" element={<Arrivals />} />
      <Route path="policies" element={<CancellationPolicies />} />
      <Route path="users" element={<Customers />} />
      <Route path="reviews" element={<ReviewModeration />} />
      <Route path="reports" element={<OperationalReports />} />
      <Route path="sandbox-payments" element={<SandboxStaff />} />
      <Route path="audit" element={<AuditStream />} />
      <Route path="*" element={<Navigate to="/admin" replace />} />
    </Routes>
  </section>;
}
