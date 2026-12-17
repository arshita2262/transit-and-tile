export function Feedback({ notice, error }) {
  const shown = notice?.text ? notice : error ? { text: error, failure: true } : null;
  return shown ? <p className={`alert py-2 ${shown.failure ? 'alert-danger' : 'alert-success'}`}
    role={shown.failure ? 'alert' : 'status'}>{shown.text}</p> : null;
}

export function Field({ label,name,id=name,value='',type='text',required=false,...props }) {
  return <div className="mb-3">
    <label htmlFor={id} className="form-label">{label}</label>
    <input id={id} name={name} defaultValue={value ?? ''} type={type} required={required} className="form-control" {...props} />
  </div>;
}

export function Area({ label,name,id=name,value='',required=false,maxLength=5000 }) {
  return <div className="mb-3">
    <label htmlFor={id} className="form-label">{label}</label>
    <textarea id={id} name={name} defaultValue={value ?? ''} required={required} maxLength={maxLength} rows={3} className="form-control" />
  </div>;
}
