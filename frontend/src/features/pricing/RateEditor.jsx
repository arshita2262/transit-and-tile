import { useState } from 'react';
import { formatCurrency,getTodayString } from '../../utils/dateUtils';
import { Field,Feedback } from '../admin/AdminFields';
import { daysAfter,readForm,staffQuery,useStaffRead,useStaffWrite } from '../admin/adminHooks';

const options = {
  DATE_SPECIFIC:'Date-specific nightly rate', SEASON:'Seasonal nightly rate',
  WEEKEND:'Weekend nightly rate', WEEKDAY:'Weekday nightly rate',
  AUTO_FIXED:'Automatic fixed discount', AUTO_PERCENT:'Automatic percentage discount',
  COUPON_FIXED:'Fixed coupon', COUPON_PERCENT:'Percentage coupon', FEE_FIXED:'Fixed additional charge',
  TAX_NET:'Tax on discounted accommodation', TAX_NET_AND_FEES:'Tax on discounted accommodation plus fees',
};

function amount(rule) {
  return rule.kind.includes('PERCENT') || rule.kind.startsWith('TAX') ? rule.value+'%' : formatCurrency(rule.value);
}

export default function RateEditor({ room,timeZone,onChange }) {
  const [kind,setKind]=useState('DATE_SPECIFIC');
  const [page,setPage]=useState([]);
  const [revision,setRevision]=useState(0);
  const [weekendEdit,setWeekendEdit]=useState(false);
  const [replacing,setReplacing]=useState(null);
  const [retiring,setRetiring]=useState(null);
  const today=getTodayString(timeZone);
  const {data,error,refreshing}=useStaffRead(`/rooms/${room.id}/pricing?`+staffQuery({before:page.at(-1)}),revision+room.version);
  const {run,pending,notice}=useStaffWrite(()=>{setRevision((n)=>n+1);onChange?.();});
  const percent=kind.includes('PERCENT')||kind.startsWith('TAX');
  const promo=kind.startsWith('COUPON')||kind.startsWith('AUTO');
  const ready=!!data&&!refreshing&&!pending;
  if(!data)return error?<Feedback error={error} />:<p role="status">Loading pricing rules…</p>;

  return <section className="card p-3 mb-3" aria-label="Room pricing rules">
    <h3 className="h5">Pricing rules · {room.name}</h3>
    <p className="small text-muted">These rules apply to future quotes only. Configured taxes and charges are for the demo; none apply by default.</p>
    <Feedback error={error} notice={notice} />
    <button type="button" className="btn btn-tt-outline btn-sm align-self-start mb-2" aria-expanded={weekendEdit}
      onClick={()=>setWeekendEdit((shown)=>!shown)}>Configure property weekends</button>
    {weekendEdit && <form className="border rounded p-3 mb-3" onSubmit={async(event)=>{
      event.preventDefault();
      const form=new FormData(event.currentTarget);
      const mask=form.getAll('weekendDay').reduce((flags,day)=>flags|Number(day),0);
      if(await run(`/hotels/${data.property.id}/pricing-weekend`,'PUT',{version:data.property.version,mask,reason:form.get('reason')},
        'Property weekend days updated.'))setWeekendEdit(false);
    }}>
      <fieldset key={data.property.version}><legend className="h6">Weekend days for this property</legend>
        <div className="d-flex flex-wrap gap-3 mb-2">
          {['Mon','Tue','Wed','Thu','Fri','Sat','Sun'].map((day,i)=><label key={day}>
            <input className="form-check-input me-1" type="checkbox" name="weekendDay" value={1<<i}
              defaultChecked={Boolean(data.property.weekendMask&(1<<i))}/>{day}
          </label>)}
        </div>
        <Field label="Weekend change reason" name="reason" id="weekendReason" maxLength={300} required/>
        <button className="btn btn-tt-primary btn-sm" disabled={!ready}>Save weekend days</button>
      </fieldset>
    </form>}
    <form className="border rounded p-3 mb-3" key={replacing?.id ?? 'new'} onSubmit={async(event)=>{
      event.preventDefault();const dom=event.currentTarget;const input=readForm(event);
      const values={version:data.version,kind,label:input.label,from:input.from,until:input.until,
        priority:Number(input.priority),value:input.value,coupon:input.coupon||null,
        minimumNights:promo?Number(input.minimumNights):1,supersedes:replacing?.id||null,reason:input.reason};
      const result=await run(`/rooms/${room.id}/pricing`,'POST',values,
        replacing?'New rule version published and old version retired.':'Pricing rule published.');
      if(result){dom.reset();setReplacing(null);setPage([]);}
    }}>
      <h4 className="h6">{replacing?`Supersede rule ${replacing.id}: ${replacing.label}`:'Publish pricing rule'}</h4>
      <div className="mb-3"><label htmlFor="pricingKind" className="form-label">Rule type</label>
        <select id="pricingKind" value={kind} onChange={(e)=>setKind(e.currentTarget.value)} className="form-select">
          {Object.entries(options).map(([value,label])=><option value={value} key={value}>{label}</option>)}
        </select>
      </div>
      <Field label="Rule label" id="priceRuleLabel" name="label" value={replacing?.label} maxLength={100} required/>
      {(kind.startsWith('TAX') || kind === 'FEE_FIXED') && <p className="small text-muted">
        The charge window is based on the property-local arrival date.
      </p>}
      <div className="row">
        <div className="col-sm-6"><Field label="First eligible night" id="priceRuleStart" name="from" value={replacing?.from||today} type="date" required/></div>
        <div className="col-sm-6"><Field label="End date (excluded)" id="priceRuleEnd" name="until" value={replacing?.until||daysAfter(today,1)} type="date" required/></div>
        <div className="col-sm-6"><Field label={percent?'Percentage':'Amount (INR)'} id="priceRuleValue" name="value" value={replacing?.value}
          type="number" min={percent?'0.0001':'0.01'} max={percent?'100':'999999999999.99'} step={percent?'0.0001':'0.01'} required/></div>
        <div className="col-sm-6"><Field label="Priority (higher wins within the same type)" id="priceRulePriority" name="priority"
          value={replacing?.priority??10} type="number" min={0} max={999} required/></div>
      </div>
      {promo && <Field label="Minimum nights" id="priceRuleNights" name="minimumNights" value={replacing?.minimumNights??1}
        type="number" min={1} max={366} required/>}
      {kind.startsWith('COUPON') && <Field label="Coupon code" id="priceRuleCoupon" name="coupon" value={replacing?.coupon}
        maxLength={32} pattern="[A-Za-z0-9][A-Za-z0-9_\x2d]{1,31}" required/>}
      <Field label="Pricing change reason" id="priceRuleReason" name="reason" maxLength={300} required/>
      <button type="submit" className="btn btn-tt-primary btn-sm me-2" disabled={!ready}>{replacing?'Publish new version':'Publish rule'}</button>
      {replacing&&<button type="button" className="btn btn-tt-outline btn-sm" onClick={()=>setReplacing(null)}>Cancel revision</button>}
    </form>
    {data.items.length===0&&<p className="small text-muted">No overrides or added charges have been configured.</p>}
    <ul className="list-group list-group-flush">
      {data.items.map((rule)=><li className="list-group-item px-0" key={rule.id}>
        <div className="d-flex flex-wrap justify-content-between gap-2">
          <div><strong>{rule.label}</strong> · {amount(rule)} · {rule.retired?'Retired':'Published'}
            <div className="small text-muted">Rule {rule.id}: {options[rule.kind]} · {rule.from} to {rule.until} (excluded)</div>
          </div>
          {!rule.retired&&<div className="d-flex gap-2">
            <button type="button" className="btn btn-tt-outline btn-sm" disabled={!ready} onClick={()=>{
              setKind(rule.kind);setReplacing(rule);setRetiring(null);
            }}>Supersede<span className="visually-hidden"> {rule.label}</span></button>
            <button type="button" className="btn btn-outline-danger btn-sm" disabled={!ready} onClick={()=>setRetiring(rule.id)}>
              Retire<span className="visually-hidden"> {rule.label}</span></button>
          </div>}
        </div>
        {retiring===rule.id&&<form className="mt-2" onSubmit={async(event)=>{
          event.preventDefault();const dataIn=readForm(event);
          if(await run(`/rooms/${room.id}/pricing/${rule.id}/retire`,'POST',{reason:dataIn.reason,version:data.version},
            'Rule retired for future quotes.'))setRetiring(null);
        }}>
          <Field label="Retirement reason" id="priceRuleRetire" name="reason" maxLength={300} required/>
          <button type="submit" className="btn btn-outline-danger btn-sm me-2" disabled={!ready}>Confirm retirement</button>
          <button type="button" className="btn btn-tt-outline btn-sm" onClick={()=>setRetiring(null)}>Keep rule</button>
        </form>}
      </li>)}
    </ul>
    <div className="d-flex gap-2">
      {page.length>0&&<button type="button" className="btn btn-tt-outline btn-sm" onClick={()=>setPage((items)=>items.slice(0,-1))}>Newer rules</button>}
      {data.nextBefore&&<button type="button" className="btn btn-tt-outline btn-sm" onClick={()=>setPage((items)=>[...items,data.nextBefore])}>Older rules</button>}
    </div>
  </section>;
}
