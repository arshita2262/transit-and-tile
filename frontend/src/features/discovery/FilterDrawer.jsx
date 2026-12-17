const filters = ['guests','minPrice','maxPrice','stars','minRating','propertyType','category','freeCancellation','availableOnly','amenity','sort','page'];

export default function FilterDrawer({ query, facets, onChange }) {
  const dated = query.has('checkIn') && query.has('checkOut');
  const chosen = new Set(query.getAll('amenity'));
  const amenities = facets?.amenities || [];
  const propertyTypes = new Set([...(facets?.propertyTypes||[]),query.get('propertyType')].filter(Boolean));
  const categories = new Set([...(facets?.roomCategories||[]),query.get('category')].filter(Boolean));

  function update(event) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const next = new URLSearchParams(query);
    filters.forEach(name=>next.delete(name));
    for (const [name,value] of form) if(String(value).trim())next.append(name,String(value).trim());
    for (const id of chosen) if(!amenities.some(item=>item.code===id))next.append('amenity',id);
    onChange(next);
  }

  return <details className="border rounded p-3 bg-white mb-3" open={filters.some(key=>query.has(key)&&key!=='page')}>
    <summary className="fw-semibold">Search filters and sorting</summary>
    <form key={query.toString()} className="mt-3" onSubmit={update}>
      <div className="row g-3">
        <div className="col-sm-6 col-xl-4"><label className="form-label" htmlFor="searchGuests">Guests in one room</label>
          <input id="searchGuests" name="guests" className="form-control" type="number" min="1" max="30" defaultValue={query.get('guests')||1} required/>
        </div>
        <div className="col-sm-6 col-xl-4"><label className="form-label" htmlFor="searchMinPrice">Minimum {dated?'stay total':'base nightly price'} (INR)</label>
          <input id="searchMinPrice" name="minPrice" className="form-control" type="number" min="0" step=".01" defaultValue={query.get('minPrice')||''}/>
        </div>
        <div className="col-sm-6 col-xl-4"><label className="form-label" htmlFor="searchMaxPrice">Maximum {dated?'stay total':'base nightly price'} (INR)</label>
          <input id="searchMaxPrice" name="maxPrice" className="form-control" type="number" min="0" step=".01" defaultValue={query.get('maxPrice')||''}/>
        </div>
        <div className="col-sm-6 col-xl-4"><label className="form-label" htmlFor="searchStars">Property stars</label>
          <select id="searchStars" name="stars" className="form-select" defaultValue={query.get('stars')||''}>
            <option value="">Any classification</option>
            {[1,2,3,4,5].map(n=><option key={n} value={n}>{n} stars</option>)}
          </select>
        </div>
        <div className="col-sm-6 col-xl-4"><label className="form-label" htmlFor="searchRating">Minimum verified rating</label>
          <input id="searchRating" name="minRating" className="form-control" type="number" min="0" max="5" step=".1" defaultValue={query.get('minRating')||''}/>
        </div>
        <div className="col-sm-6 col-xl-4"><label className="form-label" htmlFor="searchPropertyType">Property type</label>
          <select id="searchPropertyType" name="propertyType" className="form-select" defaultValue={query.get('propertyType')||''}>
            <option value="">Any property type</option>
            {[...propertyTypes].map(type=><option key={type} value={type}>{type}</option>)}
          </select>
        </div>
        <div className="col-sm-6 col-xl-4"><label className="form-label" htmlFor="searchCategory">Room category</label>
          <select id="searchCategory" name="category" className="form-select" defaultValue={query.get('category')||''}>
            <option value="">Any room category</option>
            {[...categories].map(category=><option key={category} value={category}>{category}</option>)}
          </select>
        </div>
        <div className="col-sm-6 col-xl-4"><label className="form-label" htmlFor="searchSort">Sort by</label>
          <select id="searchSort" name="sort" className="form-select" defaultValue={query.get('sort')||'relevance'}>
            <option value="relevance">Relevance</option><option value="price-asc">Price: low to high</option>
            <option value="price-desc">Price: high to low</option><option value="rating-desc">Highest verified rating</option>
            <option value="most-booked">Most booked in the last 90 days</option>
          </select>
        </div>
      </div>
      {amenities.length>0&&<fieldset className="mt-3">
        <legend className="h6">All selected amenities</legend>
        <div className="d-flex flex-wrap gap-3">
          {amenities.map(amenity=><label className="small" key={amenity.code}>
            <input type="checkbox" className="form-check-input me-1" name="amenity" value={amenity.code}
              defaultChecked={chosen.has(amenity.code)}/>{amenity.label}
          </label>)}
        </div>
      </fieldset>}
      <div className="d-flex flex-wrap gap-3 mt-3">
        <label><input type="checkbox" className="form-check-input me-2" name="freeCancellation" value="true"
          defaultChecked={query.get('freeCancellation')==='true'}/>Free cancellation</label>
        <label><input type="checkbox" className="form-check-input me-2" name="availableOnly" value="true"
          disabled={!dated} defaultChecked={query.get('availableOnly')==='true'}/>Available stays only</label>
      </div>
      <div className="mt-3 d-flex flex-wrap gap-2">
        <button type="submit" className="btn btn-tt-primary">Apply filters</button>
        <button type="button" className="btn btn-tt-outline" onClick={()=>{
          const next=new URLSearchParams(query);filters.forEach(key=>next.delete(key));onChange(next);
        }}>Clear filters</button>
      </div>
    </form>
  </details>;
}
