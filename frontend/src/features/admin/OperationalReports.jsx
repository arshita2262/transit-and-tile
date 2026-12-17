import { useState } from 'react';
import { formatCurrency,getTodayString } from '../../utils/dateUtils';
import { daysAfter,staffQuery,useStaffRead,readForm } from './adminHooks';
import { Feedback,Field } from './AdminFields';

const percent=(value)=>value==null?'Not available':Number(value).toFixed(1)+'%';
const count=(value)=>value==null?'Not available':value;
const money=(value)=>value==null?'Not available':formatCurrency(value);

export default function OperationalReports() {
  const today=getTodayString('Asia/Kolkata');
  const [property,setProperty]=useState('');
  const [query,setQuery]=useState({ from:daysAfter(today,-30),to:today,granularity:'DAY',zone:'Asia/Kolkata' });
  const [revision,setRevision]=useState(0);
  const {data:properties}=useStaffRead('/hotels?size=50');
  const {data:catalogue}=useStaffRead(property?'/hotels/'+encodeURIComponent(property):null);
  const {data,error,refreshing}=useStaffRead('/analytics?'+staffQuery(query),revision);
  const report=data?.occupancy;

  return <section aria-label="Staff operational reports">
    <h2 className="h4">Occupancy and booking reports</h2>
    <p className="text-muted">Actual room-nights come from recorded arrivals and departures. Booking value is not money collected.</p>
    <form className="card p-3 mb-4" onSubmit={event=>{
      event.preventDefault();setQuery(readForm(event));setRevision(n=>n+1);
    }}>
      <div className="row">
        <div className="col-md-4"><Field label="Start date" id="reportStart" name="from" type="date" value={query.from} required/></div>
        <div className="col-md-4"><Field label="End date (excluded)" id="reportEnd" name="to" type="date" value={query.to} required/></div>
        <div className="col-md-4"><label className="form-label" htmlFor="reportGrain">Group by</label>
          <select className="form-select" id="reportGrain" name="granularity" defaultValue={query.granularity}>
            <option value="DAY">Day</option><option value="MONTH">Month</option>
          </select>
        </div>
        <div className="col-md-4 mb-3"><label className="form-label" htmlFor="reportHotel">Property</label>
          <select className="form-select" id="reportHotel" name="hotelId" value={property} onChange={e=>setProperty(e.currentTarget.value)}>
            <option value="">All properties</option>
            {properties?.items?.map(hotel=><option key={hotel.id} value={hotel.id}>{hotel.name}</option>)}
          </select>
        </div>
        <div className="col-md-4 mb-3"><label className="form-label" htmlFor="reportRoom">Room category</label>
          <select key={property} className="form-select" id="reportRoom" name="roomId" disabled={!property}>
            <option value="">All categories</option>
            {catalogue?.rooms?.map(room=><option key={room.id} value={room.id}>{room.name}</option>)}
          </select>
        </div>
        <div className="col-md-4 mb-3"><label className="form-label" htmlFor="reportZone">Event reporting time zone</label>
          <select className="form-select" id="reportZone" name="zone" defaultValue={query.zone}>
            <option value="Asia/Kolkata">Asia/Kolkata</option><option value="UTC">UTC</option>
          </select>
        </div>
      </div>
      <button className="btn btn-tt-primary align-self-start" type="submit">Run report</button>
    </form>
    {error&&<Feedback error={error}/>}
    {(!data&&!error||refreshing)&&<p role="status">Reconciling the report…</p>}
    {data&&report&&<>
      <p className="small text-muted">Report: {data.filters.from} through {data.filters.to} (end excluded) · event time {data.filters.zone}. As of {new Date(data.asOf).toLocaleString('en-IN', {timeZone:data.filters.zone})}.</p>
      {!report.complete&&<p className="alert alert-warning py-2" role="status">
        Occupancy is unavailable for incomplete historical coverage. {report.knownCategoryNights} of {report.expectedCategoryNights} category-nights have a verified stock denominator.
      </p>}
      {report.complete&&report.occupancyPercent==null&&<p className="alert alert-warning py-2" role="status">Occupancy is unavailable because there were no sellable room-nights in this range.</p>}
      {data.legacyRecordsExcluded>0&&<p className="small text-muted">{data.legacyRecordsExcluded} older reservations lack a verified confirmation timestamp and are excluded from the trend.</p>}
      <dl className="row g-2 my-3">
        {[
          ['Actual occupancy',percent(report.occupancyPercent)],
          ['Actual occupied room-nights',count(report.occupiedRoomNights)],
          ['Sellable room-nights after blocks',count(report.sellableRoomNights)],
          ['Verified first confirmations',count(data.firstConfirmations)],
          ['Cohort cancellation rate',percent(data.cancellationPercent)],
          ['Booked value (not collected)',money(data.bookedValue)],
          ['Cancelled booking value',money(data.cancelledBookedValue)],
          ['Retained booking value',money(data.retainedBookedValue)],
          ['Average retained booking value',money(data.averageRetainedBookedValue)],
          ['Arrivals in next seven property days',count(data.upcomingArrivals)],
          ['Departures in next seven property days',count(data.upcomingDepartures)],
          ['Average actual stay length',data.averageActualLength==null?'Not available':data.averageActualLength+' nights'],
          ['Customer registrations recorded platform-wide',count(data.newCustomerAccounts)],
          ['Returning account customers',percent(data.returningCustomerPercent)],
          ['Local test email accepted / due',data.acceptedLocalEmailJobs+' / '+data.dueLocalEmailJobs],
        ].map(([label,value])=><div key={label} className="col-6 col-lg-4">
          <div className="border rounded p-2 h-100"><dt className="small text-muted">{label}</dt><dd className="h6 mb-0">{value}</dd></div>
        </div>)}
      </dl>
      <h3 className="h5">Reservation trends</h3>
      <div className="table-responsive">
        <table className="table table-sm align-middle">
          <thead><tr><th scope="col">Period start</th><th scope="col">First confirmations</th><th scope="col">Later cancelled</th><th scope="col">Booked value</th><th scope="col">Actual occupancy</th></tr></thead>
          <tbody>{data.series.map(row=><tr key={row.period}>
            <th scope="row">{row.period}</th><td>{row.firstConfirmations}</td><td>{row.cancelledFromCohort}</td>
            <td>{money(row.bookedValue)}</td><td>{percent(row.occupancy.occupancyPercent)}</td>
          </tr>)}</tbody>
        </table>
      </div>
      {[['Popular properties',data.popularHotels],['Popular destinations',data.popularDestinations],['Popular room categories',data.popularCategories]].map(([title,ranking])=>
        <section key={title} className="mb-3">
          <h3 className="h6">{title} by retained stays</h3>
          {!ranking.length?<p className="small text-muted">No verified stays in this range.</p>:<ol>
            {ranking.map(item=><li key={item.name}>{item.name} · {item.retainedBookings}</li>)}
          </ol>}
        </section>)}
    </>}
  </section>;
}
